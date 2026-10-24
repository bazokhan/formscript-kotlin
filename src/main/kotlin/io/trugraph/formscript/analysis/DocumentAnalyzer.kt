package io.trugraph.formscript.analysis

import io.trugraph.formscript.ast.ArrayType
import io.trugraph.formscript.ast.Attribute
import io.trugraph.formscript.ast.BlockDefinition
import io.trugraph.formscript.ast.BlockKind
import io.trugraph.formscript.ast.Constraint
import io.trugraph.formscript.ast.Document
import io.trugraph.formscript.ast.ComputedOption
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.LiteralExpression
import io.trugraph.formscript.ast.MatchStatement
import io.trugraph.formscript.ast.ObjectType
import io.trugraph.formscript.ast.OptionsAttribute
import io.trugraph.formscript.ast.ReferenceExpression
import io.trugraph.formscript.ast.ScalarType
import io.trugraph.formscript.ast.SourceStatement
import io.trugraph.formscript.ast.Statement
import io.trugraph.formscript.ast.TextStatement
import io.trugraph.formscript.ast.TypedAttribute
import io.trugraph.formscript.ast.TypeReference
import io.trugraph.formscript.ast.ValidateStatement
import io.trugraph.formscript.ast.ValueConstraint
import io.trugraph.formscript.lexer.Literal
import io.trugraph.formscript.runtime.StaticType
import io.trugraph.formscript.runtime.TypeName
import io.trugraph.formscript.runtime.isAssignable
import java.math.BigDecimal

/**
 * The semantic analysis of a document: the type checker over every expression, and
 * the check that a field's `value` matches the type the field declares (Spec-5.17).
 *
 * The symbol table — the check that a name refers to something that exists — is not
 * here yet; it is the next part of the runtime.
 */
class DocumentAnalyzer(
    private val resolve: (List<String>) -> StaticType? = { null },
) {

    val diagnostics = mutableListOf<Diagnostic>()

    fun analyze(document: Document): List<Diagnostic> {
        val checker = TypeChecker(resolve)
        checkStatements(document.form.body.statements, checker)
        diagnostics += checker.diagnostics
        checkDeclaredTypes(document.form.body.statements)
        checkProperties(document)
        return diagnostics
    }

    // ---------------------------------------------------------------- properties

    /** The property rules of §7 and §8 that a field must satisfy. */
    private fun checkProperties(document: Document) {
        val sources = document.form.body.statements.filterIsInstance<SourceStatement>()
            .associateBy { it.name }
        checkFieldProperties(document.form.body.statements, sources)
    }

    private fun checkFieldProperties(statements: List<Statement>, sources: Map<String, SourceStatement>) {
        for (statement in statements) {
            if (statement !is BlockDefinition) continue
            if (statement.kind == BlockKind.FIELD) checkField(statement, sources)
            if (statement.kind == BlockKind.REPEAT) checkRepeat(statement)
            checkFieldProperties(statement.body.statements, sources)
        }
    }

    private fun checkField(field: BlockDefinition, sources: Map<String, SourceStatement>) {
        val attributes = field.body.statements.filterIsInstance<Attribute>()
        val names = attributes.map { it.name }
        val typed = field.body.statements.filterIsInstance<TypedAttribute>()

        if (typed.isEmpty()) {
            diagnostics += Diagnostic("E-PROP-07", "the field `${field.name}` declares no `type`")
        }
        if ("value" in names && "default" in names) {
            diagnostics += Diagnostic("E-CONFLICT-01", "the field `${field.name}` declares both `value` and `default`")
        }
        val hasOptions = field.body.statements.any { it is OptionsAttribute }
        val hasOptionsFrom = "optionsFrom" in names
        if (hasOptions && hasOptionsFrom) {
            diagnostics += Diagnostic(
                "E-CONFLICT-06",
                "the field `${field.name}` declares both `options` and `optionsFrom`",
            )
        }
        val hidden = attributes.firstOrNull { it.name == "hidden" }
        if (hidden != null && !isBooleanLiteral(hidden.value)) {
            diagnostics += Diagnostic("E-PROP-08", "the `hidden` of `${field.name}` is not a boolean literal")
        }
        val optionsFrom = attributes.firstOrNull { it.name == "optionsFrom" }
        if (optionsFrom != null) checkOptionsFrom(field.name, optionsFrom, sources)
        checkBounds(field)
        checkPatterns(field)
    }

    /** Spec-10.22: a repeat whose `min` is above its `max`. */
    private fun checkRepeat(block: BlockDefinition) {
        val min = staticNumber(attributeValue(block, "min"))
        val max = staticNumber(attributeValue(block, "max"))
        if (min != null && max != null && min > max) {
            diagnostics += Diagnostic(
                "E-BOUND-05",
                "the repeat `${block.name}` has min ${plain(min)} greater than max ${plain(max)}",
            )
        }
    }

    /**
     * Spec-10.22: the bounds a field declares must not contradict one another.
     *
     * The type's own bound is the starting point; a `min` or `max` in the validate
     * block narrows it. A constraint above the type's upper bound is reported as
     * `E-BOUND-02` or `E-BOUND-03`, and a narrowed range that contradicts itself as
     * `E-BOUND-01`.
     */
    private fun checkBounds(field: BlockDefinition) {
        val constraints = field.body.statements.filterIsInstance<ValidateStatement>()
            .flatMap { validate -> validate.constraints.map { it.constraint } }
            .filterIsInstance<ValueConstraint>()
        if (constraints.isEmpty()) return

        val type = declaredTypeReference(field)
        val bound = (type as? ScalarType)?.bound
        var lower = bound?.lower?.toBigDecimal()
        var upper = bound?.upper?.toBigDecimal()

        for (constraint in constraints) {
            val value = staticNumber(constraint.value) ?: continue
            when (constraint.name) {
                "min" -> {
                    if (upper != null && value > upper) {
                        diagnostics += Diagnostic(
                            "E-BOUND-03",
                            "the min ${plain(value)} is above the type's upper bound of ${plain(upper)}",
                        )
                        return
                    }
                    lower = if (lower == null || value > lower) value else lower
                }
                "max" -> {
                    if (upper != null && value > upper) {
                        diagnostics += Diagnostic(
                            "E-BOUND-02",
                            "the max ${plain(value)} is above the type's upper bound of ${plain(upper)}",
                        )
                        return
                    }
                    upper = if (upper == null || value < upper) value else upper
                }
            }
        }

        if (lower != null && upper != null && lower > upper) {
            diagnostics += Diagnostic(
                "E-BOUND-01",
                "the min ${plain(lower)} is greater than the max ${plain(upper)}",
            )
            return
        }

        if (type !is ScalarType || type.name != "string") return
        var minLength = bound?.lower?.toBigDecimal()
        var maxLength = bound?.upper?.toBigDecimal()
        for (constraint in constraints) {
            val value = staticNumber(constraint.value) ?: continue
            when (constraint.name) {
                "minLength" -> {
                    minLength = if (minLength == null || value > minLength) value else minLength
                }
                "maxLength" -> {
                    maxLength = if (maxLength == null || value < maxLength) value else maxLength
                }
            }
        }
        if (minLength != null && maxLength != null && minLength > maxLength) {
            diagnostics += Diagnostic(
                "E-BOUND-01",
                "the minLength ${plain(minLength)} is greater than the maxLength ${plain(maxLength)}",
            )
        }
    }

    /** Spec-6.40: a pattern the engine cannot compile is a compile-time error. */
    private fun checkPatterns(field: BlockDefinition) {
        val constraints = field.body.statements.filterIsInstance<ValidateStatement>()
            .flatMap { validate -> validate.constraints.map { it.constraint } }
            .filterIsInstance<ValueConstraint>()
        for (constraint in constraints) {
            if (constraint.name != "pattern") continue
            val literal = (constraint.value as? LiteralExpression)?.literal as? Literal.Text ?: continue
            val verdict = PatternDialect.check(literal.value)
            if (verdict.ok) continue
            diagnostics += Diagnostic(
                "E-BOUND-04",
                "the pattern is not a valid regular expression: ${verdict.reason}",
            )
        }
    }

    private fun attributeValue(block: BlockDefinition, name: String): Expression? =
        block.body.statements.filterIsInstance<Attribute>().firstOrNull { it.name == name }?.value

    /** The number an expression denotes, when it is a static number. */
    private fun staticNumber(expression: Expression?): BigDecimal? = when (expression) {
        is LiteralExpression -> when (val literal = expression.literal) {
            is Literal.Whole -> literal.value.toBigDecimal()
            is Literal.Fraction -> literal.value
            else -> null
        }
        is io.trugraph.formscript.ast.UnaryExpression ->
            if (expression.operator == "-") staticNumber(expression.operand)?.negate() else null
        else -> null
    }

    private fun plain(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()

    /** Spec-4.26: the source must declare an array of objects. */
    private fun checkOptionsFrom(fieldName: String, attribute: Attribute, sources: Map<String, SourceStatement>) {
        val name = (attribute.value as? ReferenceExpression)?.path?.lastOrNull() ?: return
        val source = sources[name] ?: return
        val declared = source.body.statements.filterIsInstance<TypedAttribute>().firstOrNull()?.type
        val element = (declared as? ArrayType)?.element
        if (element !is ObjectType) {
            diagnostics += Diagnostic(
                "E-TYPE-02",
                "the source `$name` of `$fieldName` must declare an array of objects",
            )
        }
    }

    private fun isBooleanLiteral(expression: Expression): Boolean =
        expression is LiteralExpression && expression.literal is Literal.Flag

    private fun checkStatements(statements: List<Statement>, checker: TypeChecker) {
        for (statement in statements) {
            when (statement) {
                is Attribute -> checker.check(statement.value)
                is BlockDefinition -> checkStatements(statement.body.statements, checker)
                is ValidateStatement -> for (validation in statement.constraints) {
                    checkConstraint(validation.constraint, checker)
                }
                is MatchStatement -> {
                    checker.check(statement.subject)
                    for (arm in statement.arms) {
                        val body = arm.body
                        if (body is io.trugraph.formscript.ast.SingleStatement) {
                            checkStatements(listOf(body.statement), checker)
                        } else if (body is io.trugraph.formscript.ast.BlockBody) {
                            checkStatements(body.block.statements, checker)
                        }
                    }
                }
                is OptionsAttribute -> for (entry in statement.options.entries) {
                    if (entry is ComputedOption) checker.check(entry.label)
                }
                is TextStatement -> Unit
                else -> Unit
            }
        }
    }

    private fun checkConstraint(constraint: Constraint, checker: TypeChecker) {
        when (constraint) {
            is ValueConstraint -> {
                checker.check(constraint.value)
                constraint.guard?.let { checker.check(it) }
            }
            else -> Unit
        }
    }

    /** A field's `value` must have the type the field declares (Spec-5.17). */
    private fun checkDeclaredTypes(statements: List<Statement>) {
        for (statement in statements) {
            when (statement) {
                is BlockDefinition -> {
                    if (statement.kind == BlockKind.FIELD) {
                        val declared = declaredType(statement)
                        val value = valueExpression(statement)
                        if (declared != null && value != null) {
                            val checker = TypeChecker(resolve)
                            val actual = checker.typeOf(value)
                            if (actual.isKnown && !isAssignable(actual, declared)) {
                                diagnostics += Diagnostic(
                                    "E-TYPE-02",
                                    "the value is '${actual.name.name.lowercase()}' but the field declares '${declared.name.name.lowercase()}'",
                                )
                            }
                        }
                    }
                    checkDeclaredTypes(statement.body.statements)
                }
                else -> Unit
            }
        }
    }

    private fun declaredType(statement: BlockDefinition): StaticType? {
        val reference = declaredTypeReference(statement) ?: return null
        return typeOf(reference)
    }

    private fun declaredTypeReference(statement: BlockDefinition): TypeReference? =
        statement.body.statements.filterIsInstance<io.trugraph.formscript.ast.TypedAttribute>()
            .firstOrNull()?.type

    private fun valueExpression(statement: BlockDefinition) =
        statement.body.statements.filterIsInstance<Attribute>()
            .firstOrNull { it.name == "value" }?.value

    private fun typeOf(reference: TypeReference): StaticType? = when (reference) {
        is io.trugraph.formscript.ast.AnyType -> StaticType.ANY
        is io.trugraph.formscript.ast.ScalarType -> when (reference.name) {
            "string" -> StaticType.STRING
            "number" -> StaticType.NUMBER
            "integer" -> StaticType.INTEGER
            "boolean" -> StaticType.BOOLEAN
            "date" -> StaticType.DATE
            "datetime" -> StaticType.DATETIME
            "duration" -> StaticType.DURATION
            "file" -> StaticType.ANY
            "signature" -> StaticType.ANY
            "location" -> StaticType.ANY
            "geo" -> StaticType.ANY
            else -> null
        }
        is io.trugraph.formscript.ast.EnumType -> StaticType(TypeName.ENUM)
        is io.trugraph.formscript.ast.FileType -> StaticType(TypeName.FILE)
        is io.trugraph.formscript.ast.ObjectType -> StaticType.OBJECT
        is io.trugraph.formscript.ast.ArrayType -> StaticType.ARRAY
    }
}
