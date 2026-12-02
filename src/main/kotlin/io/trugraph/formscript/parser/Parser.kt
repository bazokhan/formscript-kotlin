package io.trugraph.formscript.parser

import io.trugraph.formscript.FormScriptException
import io.trugraph.formscript.ast.*
import io.trugraph.formscript.lexer.Literal
import io.trugraph.formscript.lexer.Token
import io.trugraph.formscript.lexer.TokenType

/**
 * The parser of FormScript, written from §4 of the specification.
 *
 * Soft keywords are resolved by position (§4.14): the parser looks at the token after
 * the word and prefers the identifier reading where both are possible.
 */
class Parser(private val tokens: List<Token>) {

    private var index = 0

    /** Inside a `match` arm pattern, `is` may be followed by a literal (§4.3). */
    private var patternMode = false

    /** The data path of the blocks the parser is inside, for the inline-label keys (Spec-4.65). */
    private val dataPath = mutableListOf<String>()

    /** The text entries the inline labels synthesise, joined into one block at the top of the form body. */
    private val synthesizedText = mutableListOf<TextEntry>()

    fun parseDocument(): Document {
        val topLevel = mutableListOf<TopLevel>()
        while (!atEof() && !current.isWord("form")) {
            topLevel += parseTopLevel()
        }
        val form = parseFormDefinition()
        if (!atEof()) fail("E-SYN-01", "content after the form definition")
        val document = Document(topLevel, form)
        checkTextKeys(document)
        return document
    }

    // ---------------------------------------------------------------- document

    private fun parseTopLevel(): TopLevel = when {
        current.isWord("include") && peek(1).type == TokenType.STRING -> parseInclude()
        current.isWord("import") && peek(1).type == TokenType.STRING -> parseImport()
        current.isWord("namespace") && peek(1).type == TokenType.STRING -> parseNamespace()
        else -> fail("E-SYN-01", "an `include`, `import` or `namespace` declaration")
    }

    private fun parseInclude(): TopLevel {
        advance()
        val path = expectString("a path to include")
        var alias: String? = null
        if (current.isWord("as")) {
            advance()
            alias = expectName("an alias")
        }
        return IncludeDirective(path, alias, parseParameterValues())
    }

    /** The values an include supplies to the module's parameters (Spec-4.56). */
    private fun parseParameterValues(): List<ParameterValue> {
        if (!current.isWord("with") || peek(1).type != TokenType.LBRACE) return emptyList()
        advance()
        expect(TokenType.LBRACE, "`{`")
        val values = mutableListOf<ParameterValue>()
        while (!at(TokenType.RBRACE)) {
            if (atEof()) fail("E-SYN-02", "a block that is never closed")
            val name = expectName("a parameter name")
            expect(TokenType.EQUALS, "`=`")
            values += ParameterValue(name, parseExpression())
            consumeSeparator()
        }
        expect(TokenType.RBRACE, "`}`")
        return values
    }

    private fun parseImport(): TopLevel {
        advance()
        val path = expectString("a path to import")
        if (!current.isWord("as")) fail("E-SYN-01", "`as`")
        advance()
        return ImportDirective(path, expectName("an alias"))
    }

    private fun parseNamespace(): TopLevel {
        advance()
        val name = expectString("a namespace name")
        return NamespaceDefinition(name, parseBlock())
    }

    private fun parseFormDefinition(): FormDefinition {
        if (!current.isWord("form")) fail("E-SYN-01", "a `form` definition")
        advance()
        val name = expectName("a form name")
        if (!current.isWord("version")) fail("E-SYN-01", "`version`")
        advance()
        expect(TokenType.EQUALS, "`=`")
        val version = expectString("a version")
        val metadata = mutableListOf<Pair<String, String>>()
        while (at(TokenType.COMMA)) {
            advance()
            val key = expectName("a form metadata key")
            if (key !in FORM_METADATA) fail("E-SYN-01", "the form metadata key `$key`")
            expect(TokenType.EQUALS, "`=`")
            metadata += key to expectString("a form metadata value")
        }
        val body = parseBlock(true)
        // Spec-4.65: the text entries the inline labels synthesised join the
        // document's catalogue as one text block at the top of the form body.
        // A synthesised key colliding with a written one is the duplicate text
        // key of Spec-4.38, which checkTextKeys reports as E-SYN-08.
        val statements = if (synthesizedText.isEmpty()) body.statements
            else listOf(TextStatement(synthesizedText.toList())) + body.statements
        return FormDefinition(name, version, metadata, Block(statements))
    }

    // ---------------------------------------------------------------- blocks

    private fun parseBlock(allowParameters: Boolean = false): Block {
        expect(TokenType.LBRACE, "`{`")
        val statements = mutableListOf<Statement>()
        while (!at(TokenType.RBRACE)) {
            if (atEof()) fail("E-SYN-02", "a block that is never closed")
            statements += parseStatement(allowParameters)
            consumeSeparator()
        }
        expect(TokenType.RBRACE, "`}`")
        return Block(statements)
    }

    private fun consumeSeparator() {
        if (at(TokenType.COMMA) || at(TokenType.SEMICOLON)) {
            advance()
            if (at(TokenType.COMMA) || at(TokenType.SEMICOLON)) fail("E-SYN-03", "two separators in a row")
        }
    }

    private fun parseStatement(allowParameters: Boolean = false): Statement {
        val token = current
        return when {
            token.isWord("param") && peek(1).isName() -> {
                if (!allowParameters) {
                    fail("E-SYN-09", "a parameter declaration must be at the top level of the form body")
                }
                parseParameter()
            }

            token.isWord("type") && peek(1).type == TokenType.EQUALS -> {
                advance()
                expect(TokenType.EQUALS, "`=`")
                TypedAttribute(parseType())
            }
            token.isWord("options") && peek(1).type == TokenType.EQUALS -> {
                advance()
                expect(TokenType.EQUALS, "`=`")
                OptionsAttribute(parseOptions())
            }
            token.isName() && peek(1).type == TokenType.EQUALS -> {
                val name = advance().text
                expect(TokenType.EQUALS, "`=`")
                Attribute(name, parseExpression())
            }
            token.isWord("match") -> parseMatch()
            token.isWord("validate") && peek(1).type == TokenType.LBRACE -> parseValidate()
            token.isWord("text") && peek(1).type == TokenType.LBRACE -> parseText()
            token.isWord("output") && peek(1).type == TokenType.LBRACE -> parseOutput()
            token.isWord("action") && peek(1).isName() -> parseAction()
            token.isWord("source") && peek(1).isName() -> parseSource()
            token.isWord("relation") && peek(1).isName() -> parseRelation()
            token.isWord("include") && peek(1).type == TokenType.STRING -> DirectiveStatement(parseInclude())
            token.isWord("import") && peek(1).type == TokenType.STRING -> DirectiveStatement(parseImport())
            token.isWord("namespace") && peek(1).type == TokenType.STRING -> DirectiveStatement(parseNamespace())
            token.isName() && BLOCK_KINDS.containsKey(token.text) -> parseBlockDefinition()
            else -> fail("E-SYN-01", "a statement")
        }
    }

    /** A parameter of the document that declares it (Spec-4.54). */
    private fun parseParameter(): Statement {
        advance()
        val name = expectName("a parameter name")
        if (!at(TokenType.EQUALS)) return ParameterStatement(name, null)
        advance()
        return ParameterStatement(name, parseExpression())
    }

    private fun parseBlockDefinition(): Statement {
        val kind = BLOCK_KINDS.getValue(current.text)
        advance()
        val name = if (kind == BlockKind.PAGE) {
            if (current.type != TokenType.STRING) fail("E-SYN-01", "a page name as a string")
            expectString("a page name")
        } else {
            if (current.type == TokenType.STRING) fail("E-SYN-01", "a block name as an identifier")
            expectName("a block name")
        }

        // §4.17 shorthand header: a positional `: type_ref`, boolean flags, and
        // at most one inline label, each expanded to ordinary body statements.
        val expanded = mutableListOf<Statement>()
        if (at(TokenType.COLON)) {
            if (kind != BlockKind.FIELD && kind != BlockKind.CHOICE) {
                fail("E-SYN-10", "a `${kind.name.lowercase()}` block cannot declare a header type")
            }
            advance()
            expanded += TypedAttribute(parseType())
        }

        // Header items are greedy over the flag words and one string literal;
        // the header ends at the first token that is neither (Spec-4.64).
        var inlineLabel: String? = null
        while (!atEof() && !at(TokenType.LBRACE)) {
            val token = current
            if (token.isName() && token.text in BOOLEAN_FLAGS) {
                advance()
                expanded += Attribute(token.text, LiteralExpression(Literal.Flag(true)))
                continue
            }
            if (token.type == TokenType.STRING) {
                if (inlineLabel != null) fail("E-SYN-11", "a block header carries at most one inline label")
                advance()
                inlineLabel = (token.literal as Literal.Text).value
                continue
            }
            break
        }

        // Spec-4.65: the inline label's text key is the entity's own data path.
        val dataBearing = kind != BlockKind.SECTION && kind != BlockKind.PAGE && kind != BlockKind.STATE
        if (inlineLabel != null) {
            val key = (dataPath + name).joinToString(".")
            expanded += Attribute("label", CallExpression("t", listOf(LiteralExpression(Literal.Text(key)))))
            synthesizedText += TextEntry(key, inlineLabel, emptyMap())
        }

        // A block with a non-empty header MAY omit the braces; its body is then
        // empty (§4.17). A block with no header keeps the old grammar: the
        // braces are required.
        val hasHeader = expanded.isNotEmpty()
        if (dataBearing) dataPath += name
        val body = if (hasHeader && !at(TokenType.LBRACE)) Block(emptyList()) else parseBlock()
        if (dataBearing) dataPath.removeAt(dataPath.lastIndex)

        // A body statement that repeats a header declaration is a conflict
        // (Spec-4.63 - Spec-4.65).
        for (statement in expanded) {
            val duplicate = body.statements.any { inner ->
                when (statement) {
                    is TypedAttribute -> inner is TypedAttribute
                    is Attribute -> inner is Attribute && inner.name == statement.name
                    else -> false
                }
            }
            if (duplicate) when (statement) {
                is TypedAttribute -> fail("E-CONFLICT-07", "the header and the body both declare a type")
                is Attribute -> fail("E-CONFLICT-08", "the header and the body both declare `${statement.name}`")
                else -> Unit
            }
        }

        return BlockDefinition(kind, name, Block(expanded + body.statements))
    }

    private fun parseMatch(): Statement {
        advance()
        val subject = parseExpression()
        expect(TokenType.LBRACE, "`{`")
        val arms = mutableListOf<MatchArm>()
        while (!at(TokenType.RBRACE)) {
            if (atEof()) fail("E-SYN-02", "a `match` block that is never closed")
            arms += parseMatchArm()
            consumeSeparator()
        }
        expect(TokenType.RBRACE, "`}`")
        return MatchStatement(subject, arms)
    }

    private fun parseMatchArm(): MatchArm {
        val mark = index
        val pattern = tryParsePattern()
        if (pattern != null && at(TokenType.ARROW)) {
            advance()
            return MatchArm(pattern, parseArmBody())
        }
        index = mark
        return MatchArm(null, parseArmBody())
    }

    private fun tryParsePattern(): Pattern? {
        val token = current
        if (token.isWord("default") && peek(1).type == TokenType.ARROW) {
            advance()
            return DefaultPattern
        }
        if (atLiteral()) {
            advance()
            return LiteralPattern(token.literal!!)
        }
        patternMode = true
        val subject = try {
            parseExpression()
        } catch (error: FormScriptException) {
            patternMode = false
            return null
        }
        patternMode = false
        return if (subject is IsLiteralExpression) IsPattern(subject.subject, subject.literal) else null
    }

    private fun parseArmBody(): Body =
        if (at(TokenType.LBRACE)) BlockBody(parseBlock()) else SingleStatement(parseStatement())

    private fun parseValidate(): Statement {
        advance()
        expect(TokenType.LBRACE, "`{`")
        val constraints = mutableListOf<Validation>()
        while (!at(TokenType.RBRACE)) {
            if (atEof()) fail("E-SYN-02", "a `validate` block that is never closed")
            constraints += parseValidation()
            consumeSeparator()
        }
        expect(TokenType.RBRACE, "`}`")
        return ValidateStatement(constraints)
    }

    private fun parseValidation(): Validation {
        var severity = "error"
        if (current.isWord("warn")) {
            advance()
            severity = "warning"
        }
        val name = current.text
        advance()
        val constraint = when (name) {
            "required", "accepted", "email", "phone", "url" -> SimpleConstraint(name, parseGuard())
            "min", "max", "minLength", "maxLength", "pattern", "multipleOf" -> {
                expect(TokenType.EQUALS, "`=`")
                ValueConstraint(name, parseExpression(), parseGuard())
            }
            "custom" -> {
                expect(TokenType.EQUALS, "`=`")
                ValueConstraint(name, parseExpression(), null)
            }
            "in", "notIn" -> {
                expect(TokenType.EQUALS, "`=`")
                expect(TokenType.LBRACKET, "`[`")
                val values = mutableListOf<Expression>()
                while (!at(TokenType.RBRACKET)) {
                    values += parseExpression()
                    if (at(TokenType.COMMA)) advance()
                }
                expect(TokenType.RBRACKET, "`]`")
                ListConstraint(name, values, parseGuard())
            }
            "unique", "equal", "notEqual" -> {
                expect(TokenType.EQUALS, "`=`")
                PathConstraint(name, parsePathRef(), parseGuard())
            }
            "cross" -> {
                expect(TokenType.EQUALS, "`=`")
                val path = parsePathRef()
                expect(TokenType.COMMA, "`,`")
                CrossConstraint(path, expectString("a message"), parseGuard())
            }
            else -> fail("E-SYN-01", "a validation constraint")
        }
        return Validation(severity, constraint)
    }

    private fun parseGuard(): Expression? {
        if (!current.isWord("when")) return null
        advance()
        return parseExpression()
    }

    private fun parseText(): Statement {
        advance()
        expect(TokenType.LBRACE, "`{`")
        val entries = mutableListOf<TextEntry>()
        val seen = mutableSetOf<String>()
        while (!at(TokenType.RBRACE)) {
            if (atEof()) fail("E-SYN-02", "a `text` block that is never closed")
            val key = expectString("a text key")
            if (!seen.add(key)) fail("E-SYN-08", "the duplicate text key `$key`")
            expect(TokenType.COLON, "`:`")
            if (at(TokenType.LBRACE)) {
                advance()
                var default: String? = null
                val translations = mutableMapOf<String, String>()
                while (!at(TokenType.RBRACE)) {
                    val locale = expectString("a locale tag")
                    expect(TokenType.COLON, "`:`")
                    val value = expectString("a translation")
                    if (locale == "default") default = value else translations[locale] = value
                    if (at(TokenType.COMMA)) advance()
                }
                expect(TokenType.RBRACE, "`}`")
                entries += TextEntry(key, default, translations)
            } else {
                entries += TextEntry(key, expectString("a text value"), emptyMap())
            }
            consumeSeparator()
        }
        expect(TokenType.RBRACE, "`}`")
        return TextStatement(entries)
    }

    private fun parseOutput(): Statement {
        advance()
        expect(TokenType.LBRACE, "`{`")
        val entries = mutableListOf<OutputEntry>()
        while (!at(TokenType.RBRACE)) {
            if (atEof()) fail("E-SYN-02", "an `output` block that is never closed")
            val path = parsePathRef()
            expect(TokenType.COLON, "`:`")
            entries += OutputEntry(path, parseType())
            consumeSeparator()
        }
        expect(TokenType.RBRACE, "`}`")
        return OutputStatement(entries)
    }

    private fun parseAction(): Statement {
        advance()
        val name = expectName("an action name")
        return ActionStatement(name, parseBlock())
    }

    private fun parseSource(): Statement {
        advance()
        val name = expectName("a source name")
        return SourceStatement(name, parseBlock())
    }

    private fun parseRelation(): Statement {
        advance()
        val name = expectName("a relation name")
        expect(TokenType.LBRACE, "`{`")
        if (!current.isWord("hold")) fail("E-SYN-01", "a `hold` clause")
        advance()
        val held = parsePathRef()
        consumeSeparator()
        val equations = mutableListOf<RelationEquation>()
        while (!at(TokenType.RBRACE)) {
            if (atEof()) fail("E-SYN-02", "a `relation` block that is never closed")
            val path = parsePathRef()
            expect(TokenType.EQUALS, "`=`")
            equations += RelationEquation(path, parseExpression())
            consumeSeparator()
        }
        expect(TokenType.RBRACE, "`}`")
        return RelationStatement(name, held, equations)
    }

    private fun parsePathRef(): List<String> {
        val path = mutableListOf(expectName("a field path"))
        while (at(TokenType.DOT)) {
            advance()
            path += expectName("a field path")
        }
        return path
    }

    // ---------------------------------------------------------------- types

    private fun parseType(): TypeReference {
        val token = current
        val name = token.text
        return when {
            token.isWord("any") -> { advance(); AnyType }
            token.isWord("boolean") -> { advance(); ScalarType("boolean", null) }
            token.isWord("signature") -> { advance(); ScalarType("signature", null) }
            token.isWord("location") -> { advance(); ScalarType("location", null) }
            token.isWord("string") -> { advance(); ScalarType("string", parseOptionalBound()) }
            token.isWord("number") -> { advance(); ScalarType("number", parseOptionalBound()) }
            token.isWord("integer") -> { advance(); ScalarType("integer", parseOptionalBound()) }
            token.isWord("date") -> { advance(); ScalarType("date", null, parseOptionalFormat()) }
            token.isWord("datetime") -> { advance(); ScalarType("datetime", null, parseOptionalFormat()) }
            token.isWord("duration") -> { advance(); ScalarType("duration", null, parseOptionalFormat()) }
            token.isWord("geo") -> { advance(); ScalarType("geo", parseOptionalBound()) }
            token.isWord("enum") -> { advance(); EnumType(parseEnumOptions()) }
            token.isWord("file") -> { advance(); parseFileType() }
            token.isWord("object") -> { advance(); ObjectType(parseObjectMembers()) }
            token.isWord("array") -> { advance(); parseArrayType() }
            else -> fail("E-SYN-04", "a type reference")
        }
    }

    private fun parseOptionalBound(): Bound? = if (at(TokenType.LPAREN)) parseBound() else null

    private fun parseBound(): Bound {
        expect(TokenType.LPAREN, "`(`")
        var lower: Long? = null
        var upper: Long? = null
        if (at(TokenType.INT)) lower = boundValue(advance())
        expect(TokenType.DOTDOT, "`..`")
        if (at(TokenType.INT)) upper = boundValue(advance())
        expect(TokenType.RPAREN, "`)`")
        return Bound(lower, upper)
    }

    private fun boundValue(token: Token): Long {
        val value = (token.literal as Literal.Whole).value
        if (value.bitLength() > 62) fail("E-SYN-04", "a bound that does not fit in a 64-bit integer")
        return value.toLong()
    }

    private fun parseOptionalFormat(): String? {
        if (!at(TokenType.LPAREN)) return null
        advance()
        val format = expectString("a format")
        expect(TokenType.RPAREN, "`)`")
        return format
    }

    private fun parseEnumOptions(): List<EnumOption> {
        expect(TokenType.LPAREN, "`(`")
        val options = mutableListOf<EnumOption>()
        while (!at(TokenType.RPAREN)) {
            // Spec-4.66: a bare identifier expands to "key" = "key".
            if (current.isName()) {
                val key = advance().text
                options += EnumOption(key, key)
                if (at(TokenType.COMMA)) advance()
                continue
            }
            val key = expectString("an option key")
            var label: String? = null
            if (at(TokenType.EQUALS)) {
                advance()
                label = expectString("an option label")
            }
            options += EnumOption(key, label)
            if (at(TokenType.COMMA)) advance()
        }
        expect(TokenType.RPAREN, "`)`")
        return options
    }

    private fun parseFileType(): FileType {
        expect(TokenType.LPAREN, "`(`")
        val formats = expectString("a list of file formats")
        var size: SizeBound? = null
        if (at(TokenType.COMMA)) {
            advance()
            val token = current
            if (token.type != TokenType.SIZE) fail("E-SYN-04", "a size bound")
            advance()
            size = SizeBound((token.literal as Literal.Size).value, (token.literal as Literal.Size).unit)
        }
        expect(TokenType.RPAREN, "`)`")
        return FileType(formats, size)
    }

    private fun parseObjectMembers(): List<ObjectMember> {
        if (!at(TokenType.LBRACE)) return emptyList()
        advance()
        val members = mutableListOf<ObjectMember>()
        while (!at(TokenType.RBRACE)) {
            val name = expectName("a member name")
            expect(TokenType.COLON, "`:`")
            members += ObjectMember(name, parseType())
            consumeSeparator()
        }
        expect(TokenType.RBRACE, "`}`")
        return members
    }

    private fun parseArrayType(): ArrayType {
        val bound = parseOptionalBound()
        var element: TypeReference? = null
        if (current.isWord("of")) {
            advance()
            element = parseType()
        }
        return ArrayType(bound, element)
    }

    private fun parseOptions(): OptionsDefinition {
        expect(TokenType.LBRACKET, "`[`")
        val entries = mutableListOf<OptionEntry>()
        while (!at(TokenType.RBRACKET)) {
            val key = expectString("an option key")
            when {
                at(TokenType.EQUALS) -> {
                    advance()
                    entries += StaticOption(key, expectString("an option label"))
                }
                at(TokenType.ARROW) -> {
                    advance()
                    entries += ComputedOption(key, parseExpression())
                }
                else -> fail("E-SYN-01", "`=` or `->` in an option list")
            }
            if (at(TokenType.COMMA)) advance()
        }
        expect(TokenType.RBRACKET, "`]`")
        return OptionsDefinition(entries)
    }

    // ---------------------------------------------------------------- expressions

    private fun parseExpression(): Expression = parseTernary()

    private fun parseTernary(): Expression {
        val condition = parseNullCoalesce()
        if (!at(TokenType.QUESTION)) return condition
        advance()
        val then = parseExpression()
        expect(TokenType.COLON, "`:`")
        return TernaryExpression(condition, then, parseExpression())
    }

    private fun parseNullCoalesce(): Expression {
        var left = parseLogicalOr()
        while (at(TokenType.COALESCE)) {
            advance()
            left = BinaryExpression("??", left, parseLogicalOr())
        }
        return left
    }

    private fun parseLogicalOr(): Expression {
        var left = parseLogicalAnd()
        while (current.isWord("or")) {
            advance()
            left = LogicalExpression("or", left, parseLogicalAnd())
        }
        return left
    }

    private fun parseLogicalAnd(): Expression {
        var left = parseEquality()
        while (current.isWord("and")) {
            advance()
            left = LogicalExpression("and", left, parseEquality())
        }
        return left
    }

    private fun parseEquality(): Expression {
        var left = parseRelational()
        while (at(TokenType.EQ) || at(TokenType.NE)) {
            val operator = if (at(TokenType.EQ)) "==" else "!="
            advance()
            left = BinaryExpression(operator, left, parseRelational())
        }
        return left
    }

    private fun parseRelational(): Expression {
        var left = parseAdditive()
        while (true) {
            when {
                at(TokenType.LT) -> { advance(); left = BinaryExpression("<", left, parseAdditive()) }
                at(TokenType.LE) -> { advance(); left = BinaryExpression("<=", left, parseAdditive()) }
                at(TokenType.GT) -> { advance(); left = BinaryExpression(">", left, parseAdditive()) }
                at(TokenType.GE) -> { advance(); left = BinaryExpression(">=", left, parseAdditive()) }
                current.isWord("in") -> { advance(); left = BinaryExpression("in", left, parseAdditive()) }
                current.isWord("is") -> {
                    advance()
                    left = parseIsTail(left)
                    break
                }
                current.isWord("matches") && peek(1).type == TokenType.STRING -> {
                    advance()
                    val pattern = expectString("a regular expression")
                    left = MatchesExpression(left, LiteralExpression(Literal.Text(pattern)))
                    break
                }
                else -> break
            }
        }
        return left
    }

    private fun parseIsTail(subject: Expression): Expression {
        if (current.isWord("between")) {
            advance()
            val lower = parseAdditive()
            if (!current.isWord("and")) fail("E-SYN-01", "`and` in a `between` test")
            advance()
            return BetweenExpression(subject, lower, parseAdditive())
        }
        if (patternMode && atLiteral()) {
            val literal = advance().literal!!
            return IsLiteralExpression(subject, literal)
        }
        return AbsenceTestExpression(subject, parseAbsenceTest())
    }

    private fun parseAbsenceTest(): String {
        val name = when {
            current.isWord("known") -> "known"
            current.isWord("unknown") -> "unknown"
            current.isWord("absent") -> "absent"
            current.isWord("empty") -> "empty"
            current.isWord("inapplicable") -> "inapplicable"
            else -> fail("E-SYN-01", "an absence test")
        }
        advance()
        return name
    }

    private fun parseAdditive(): Expression {
        var left = parseMultiplicative()
        while (at(TokenType.PLUS) || at(TokenType.MINUS)) {
            val operator = if (at(TokenType.PLUS)) "+" else "-"
            advance()
            left = BinaryExpression(operator, left, parseMultiplicative())
        }
        return left
    }

    private fun parseMultiplicative(): Expression {
        var left = parseUnary()
        while (at(TokenType.STAR) || at(TokenType.SLASH) || at(TokenType.PERCENT)) {
            val operator = when {
                at(TokenType.STAR) -> "*"
                at(TokenType.SLASH) -> "/"
                else -> "%"
            }
            advance()
            left = BinaryExpression(operator, left, parseUnary())
        }
        return left
    }

    private fun parseUnary(): Expression = when {
        at(TokenType.BANG) -> { advance(); UnaryExpression("!", parseUnary()) }
        current.isWord("not") -> { advance(); UnaryExpression("not", parseUnary()) }
        at(TokenType.MINUS) -> { advance(); UnaryExpression("-", parseUnary()) }
        else -> parsePostfix()
    }

    private fun parsePostfix(): Expression {
        var target = parsePrimary()
        while (true) {
            when {
                at(TokenType.DOT) -> {
                    advance()
                    if (at(TokenType.STAR)) {
                        advance()
                        target = WildcardExpression(target)
                    } else {
                        target = SelectorExpression(target, expectName("a property name"))
                    }
                }
                at(TokenType.LPAREN) -> {
                    val callee = when (target) {
                        is ReferenceExpression -> target.path.last()
                        else -> fail("E-SYN-01", "a function call")
                    }
                    target = CallExpression(callee, parseArguments())
                }
                at(TokenType.LBRACKET) -> {
                    advance()
                    val index = parseExpression()
                    expect(TokenType.RBRACKET, "`]`")
                    target = IndexExpression(target, index)
                }
                else -> return target
            }
        }
    }

    private fun parsePrimary(): Expression {
        val token = current
        return when {
            token.isWord("if") -> parseConditional()
            at(TokenType.LPAREN) -> {
                advance()
                val expression = parseExpression()
                expect(TokenType.RPAREN, "`)`")
                expression
            }
            at(TokenType.LBRACKET) -> parseArrayLiteral()
            at(TokenType.LBRACE) -> parseObjectLiteral()
            at(TokenType.DOLLAR) -> parseRuntimeReference()
            token.isWord("self") -> { advance(); SelfExpression }
            token.isWord("true") -> { advance(); LiteralExpression(Literal.Flag(true)) }
            token.isWord("false") -> { advance(); LiteralExpression(Literal.Flag(false)) }
            token.isWord("null") -> { advance(); LiteralExpression(Literal.NullValue) }
            token.isWord("inapplicable") -> { advance(); LiteralExpression(Literal.InapplicableValue) }
            atLiteral() -> { advance(); LiteralExpression(token.literal!!) }
            token.isName() || token.isWord("any") -> {
                if (token.text in COMPREHENSION_HEADS &&
                    peek(1).type == TokenType.LPAREN &&
                    peek(2).isName() &&
                    peek(3).isWord("in")
                ) {
                    parseComprehension()
                } else {
                    advance()
                    ReferenceExpression(listOf(token.text))
                }
            }
            else -> fail("E-SYN-01", "an expression")
        }
    }

    private fun parseConditional(): Expression {
        advance()
        expect(TokenType.LPAREN, "`(`")
        val condition = parseExpression()
        expect(TokenType.RPAREN, "`)`")
        val then = parseExpression()
        if (!current.isWord("else")) fail("E-SYN-01", "`else`")
        advance()
        return ConditionalExpression(condition, then, parseExpression())
    }

    private fun parseRuntimeReference(): Expression {
        advance()
        if (current.isWord("this")) {
            advance()
            return RuntimeExpression(listOf("this"))
        }
        val path = mutableListOf(expectName("a runtime path"))
        while (at(TokenType.DOT)) {
            advance()
            path += expectName("a namespace path segment")
        }
        return RuntimeExpression(path)
    }

    private fun parseArrayLiteral(): Expression {
        expect(TokenType.LBRACKET, "`[`")
        val items = mutableListOf<Expression>()
        while (!at(TokenType.RBRACKET)) {
            items += parseExpression()
            if (at(TokenType.COMMA)) advance()
        }
        expect(TokenType.RBRACKET, "`]`")
        return ArrayExpression(items)
    }

    private fun parseObjectLiteral(): Expression {
        expect(TokenType.LBRACE, "`{`")
        val entries = mutableListOf<ObjectEntry>()
        while (!at(TokenType.RBRACE)) {
            val token = current
            val name = if (token.type == TokenType.STRING) {
                advance()
                (token.literal as Literal.Text).value
            } else {
                expectName("an object key")
            }
            expect(TokenType.COLON, "`:`")
            entries += ObjectEntry(name, parseExpression())
            if (at(TokenType.COMMA)) advance()
        }
        expect(TokenType.RBRACE, "`}`")
        return ObjectExpression(entries)
    }

    private fun parseComprehension(): Expression {
        val head = advance().text
        expect(TokenType.LPAREN, "`(`")
        val variable = expectName("a binding name")
        if (!current.isWord("in")) fail("E-SYN-01", "`in`")
        advance()
        val source = parseExpression()
        expect(TokenType.COMMA, "`,`")
        val body = parseExpression()
        var accumulator: Expression? = null
        if (at(TokenType.COMMA)) {
            advance()
            accumulator = parseExpression()
        }
        expect(TokenType.RPAREN, "`)`")
        return ComprehensionExpression(head, variable, source, body, accumulator)
    }

    private fun parseArguments(): List<Expression> {
        expect(TokenType.LPAREN, "`(`")
        val args = mutableListOf<Expression>()
        while (!at(TokenType.RPAREN)) {
            args += parseExpression()
            if (at(TokenType.COMMA)) advance()
        }
        expect(TokenType.RPAREN, "`)`")
        return args
    }

    // ---------------------------------------------------------------- text keys

    /** A text key must not appear twice in the merged catalogue (Spec-4.38). */
    private fun checkTextKeys(document: Document) {
        val seen = mutableSetOf<String>()
        for (top in document.topLevel) {
            if (top is NamespaceDefinition) collectTextKeys(top.body.statements, seen)
        }
        collectTextKeys(document.form.body.statements, seen)
    }

    private fun collectTextKeys(statements: List<Statement>, seen: MutableSet<String>) {
        for (statement in statements) {
            when (statement) {
                is TextStatement -> for (entry in statement.entries) {
                    if (!seen.add(entry.key)) fail("E-SYN-08", "the duplicate text key `${entry.key}`")
                }
                is BlockDefinition -> collectTextKeys(statement.body.statements, seen)
                is ActionStatement -> collectTextKeys(statement.body.statements, seen)
                is SourceStatement -> collectTextKeys(statement.body.statements, seen)
                is DirectiveStatement -> if (statement.directive is NamespaceDefinition) {
                    collectTextKeys(statement.directive.body.statements, seen)
                }
                else -> Unit
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private val current: Token get() = tokens[index]

    private fun at(type: TokenType): Boolean = current.type == type

    private fun atEof(): Boolean = current.type == TokenType.EOF

    private fun advance(): Token {
        val token = current
        if (index < tokens.size - 1) index++
        return token
    }

    private fun peek(offset: Int): Token = tokens[minOf(index + offset, tokens.size - 1)]

    private fun expect(type: TokenType, what: String): Token {
        if (!at(type)) fail("E-SYN-01", "expected $what")
        return advance()
    }

    private fun expectName(what: String): String {
        if (!current.isName()) fail("E-SYN-01", "expected $what")
        return advance().text
    }

    private fun expectString(what: String): String {
        if (current.type != TokenType.STRING) fail("E-SYN-01", "expected $what")
        return (advance().literal as Literal.Text).value
    }

    private fun atLiteral(): Boolean = when (current.type) {
        TokenType.INT, TokenType.DECIMAL, TokenType.STRING, TokenType.DURATION, TokenType.DATE, TokenType.DATETIME -> true
        else -> current.isWord("true") || current.isWord("false") || current.isWord("null") || current.isWord("inapplicable")
    }

    private fun fail(code: String, detail: String): Nothing =
        throw FormScriptException(code, detail, current.line, current.column)

    private companion object {
        /** §4.1: the metadata keys a form may carry. */
        val FORM_METADATA = setOf("title", "locale", "profile")

        /** §4.2: the block kinds, with the keyword that introduces them. */
        val BLOCK_KINDS = mapOf(
            "field" to BlockKind.FIELD,
            "group" to BlockKind.GROUP,
            "repeat" to BlockKind.REPEAT,
            "section" to BlockKind.SECTION,
            "choice" to BlockKind.CHOICE,
            "state" to BlockKind.STATE,
            "page" to BlockKind.PAGE,
        )

        /** §4.17: the boolean flags a shorthand header may carry. */
        val BOOLEAN_FLAGS = setOf("required", "hidden", "readonly", "overridable", "inline")

        /** §4.6: the heads of a comprehension. */
        val COMPREHENSION_HEADS = setOf("map", "filter", "count", "sum", "any", "all", "reduce")
    }
}
