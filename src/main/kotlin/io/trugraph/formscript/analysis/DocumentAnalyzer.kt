package io.trugraph.formscript.analysis

import io.trugraph.formscript.ast.ArrayType
import io.trugraph.formscript.ast.Attribute
import io.trugraph.formscript.ast.Block
import io.trugraph.formscript.ast.BlockDefinition
import io.trugraph.formscript.ast.BlockKind
import io.trugraph.formscript.ast.ComputedOption
import io.trugraph.formscript.ast.Document
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.LiteralExpression
import io.trugraph.formscript.ast.MatchStatement
import io.trugraph.formscript.ast.ObjectType
import io.trugraph.formscript.ast.OptionsAttribute
import io.trugraph.formscript.ast.OutputStatement
import io.trugraph.formscript.ast.ParameterStatement
import io.trugraph.formscript.ast.ReferenceExpression
import io.trugraph.formscript.ast.RelationStatement
import io.trugraph.formscript.ast.ScalarType
import io.trugraph.formscript.ast.SingleStatement
import io.trugraph.formscript.ast.SourceStatement
import io.trugraph.formscript.ast.TypedAttribute
import io.trugraph.formscript.ast.ValidateStatement
import io.trugraph.formscript.ast.ValueConstraint
import io.trugraph.formscript.lexer.Literal
import io.trugraph.formscript.runtime.StaticType
import io.trugraph.formscript.runtime.isAssignable
import java.math.BigDecimal

/**
 * The semantic analysis of a document: the type checker over every expression, the
 * check that a field's `value` matches the type the field declares (Spec-5.17), the
 * property rules of §7 and §8, the bounds of Spec-10.22 and the cost model of §6.6.
 *
 * The symbol table is here too: a name must refer to something that exists
 * (`E-REF-01`), and the computed values must not form a cycle (`E-CYCLE-01`).
 */
class DocumentAnalyzer {

    val diagnostics = mutableListOf<Diagnostic>()

    private var sources: Map<String, SourceStatement> = emptyMap()

    private var documentCost = 0L

    fun analyze(document: Document): List<Diagnostic> {
        val walk = Walk(buildScopes(document))
        sources = document.form.body.statements.filterIsInstance<SourceStatement>()
            .associateBy { it.name }
        for (duplicate in walk.scopes.duplicates) {
            diagnostics += Diagnostic("E-REF-02", "'$duplicate' is declared more than once in the same scope")
        }
        walk.visitBlock(document.form.body, walk.scopes.root, emptyList(), "form")

        val cycle = findCycle(walk.derived)
        if (cycle != null) {
            diagnostics += Diagnostic("E-CYCLE-01", "computed cycle: ${cycle.joinToString(" → ")}")
        }
        if (documentCost > MAX_DOCUMENT_COST) {
            diagnostics += Diagnostic(
                "E-COST-01",
                "the document costs $documentCost, over the budget of $MAX_DOCUMENT_COST",
            )
        }
        return diagnostics
    }

    /** The state of one walk over a document. */
    private inner class Walk(val scopes: ScopeResult) {
        val derived = linkedMapOf<String, List<String>>()

        fun visitBlock(
            block: Block,
            scope: Scope,
            prefix: List<String>,
            entity: String,
        ) {
            for (statement in block.statements) {
                when (statement) {
                    is Attribute -> checkExpression(statement.value, scope)
                    is TypedAttribute -> Unit
                    is OptionsAttribute -> for (entry in statement.options.entries) {
                        if (entry is ComputedOption) checkExpression(entry.label, scope)
                    }
                    is BlockDefinition -> visitBlockDefinition(statement, scope, prefix, entity)
                    is MatchStatement -> {
                        checkExpression(statement.subject, scope)
                        for (arm in statement.arms) {
                            val body = arm.body
                            if (body is SingleStatement) {
                                visitBlock(Block(listOf(body.statement)), scope, prefix, entity)
                            } else if (body is io.trugraph.formscript.ast.BlockBody) {
                                visitBlock(body.block, scope, prefix, entity)
                            }
                        }
                    }
                    is ValidateStatement -> for (validation in statement.constraints) {
                        val constraint = validation.constraint
                        if (constraint is ValueConstraint) {
                            checkExpression(constraint.value, scope)
                            constraint.guard?.let { checkExpression(it, scope) }
                        }
                    }
                    is ParameterStatement -> diagnostics += Diagnostic(
                        "E-REF-09",
                        "this document declares parameters and has not been composed",
                    )
                    is RelationStatement -> for (equation in statement.equations) {
                        checkExpression(equation.value, scope)
                    }
                    is OutputStatement -> checkOutput(statement, scope, entity)
                    is io.trugraph.formscript.ast.ActionStatement -> {
                        val bodyScope = scopes.bodyScopes[statement] ?: scope
                        visitBlock(statement.body, bodyScope, prefix + statement.name, "action")
                    }
                    is SourceStatement -> {
                        val bodyScope = scopes.bodyScopes[statement] ?: scope
                        visitBlock(statement.body, bodyScope, prefix + statement.name, "source")
                    }
                    else -> Unit
                }
            }
        }

        private fun visitBlockDefinition(
            block: BlockDefinition,
            scope: Scope,
            prefix: List<String>,
            entity: String,
        ) {
            val bodyScope = scopes.bodyScopes[block] ?: scope
            val path = prefix + block.name
            val kind = entityName(block.kind)

            if (block.kind == BlockKind.FIELD || block.kind == BlockKind.CHOICE) {
                checkField(block, bodyScope)
                checkBounds(block)
                checkPatterns(block)
                val value = attributeValue(block, "value")
                if (value != null) {
                    derived["${path.joinToString(".")}.value"] =
                        readPaths(value, scope).map { "$it.value" }
                }
            }
            if (block.kind == BlockKind.REPEAT) checkRepeat(block)

            val childPrefix = if (isDataBearing(declarationKindOf(block.kind))) path else prefix
            visitBlock(block.body, bodyScope, childPrefix, kind)
        }
    }

    private fun entityName(kind: BlockKind): String = when (kind) {
        BlockKind.FIELD -> "field"
        BlockKind.GROUP -> "group"
        BlockKind.REPEAT -> "repeat"
        BlockKind.SECTION -> "section"
        BlockKind.CHOICE -> "choice"
        BlockKind.STATE -> "state"
        BlockKind.PAGE -> "page"
    }

    private fun declarationKindOf(kind: BlockKind): DeclarationKind = when (kind) {
        BlockKind.FIELD -> DeclarationKind.FIELD
        BlockKind.GROUP -> DeclarationKind.GROUP
        BlockKind.REPEAT -> DeclarationKind.REPEAT
        BlockKind.SECTION -> DeclarationKind.SECTION
        BlockKind.CHOICE -> DeclarationKind.CHOICE
        BlockKind.STATE -> DeclarationKind.STATE
        BlockKind.PAGE -> DeclarationKind.PAGE
    }

    /** Checks an expression, and everything inside it, in a scope. */
    private fun checkExpression(expression: Expression, scope: Scope) {
        val checker = TypeChecker(scope)
        checker.check(expression)
        diagnostics += checker.diagnostics

        val breakdown = costOf(expression, scope)
        when (breakdown) {
            is CostBreakdown.Unbounded -> diagnostics += Diagnostic(
                "E-COST-01",
                "the expression iterates an unbounded collection: ${breakdown.reason}",
            )
            is CostBreakdown.Finite -> {
                if (breakdown.cost > MAX_EXPRESSION_COST) {
                    diagnostics += Diagnostic(
                        "E-COST-01",
                        "the expression costs ${breakdown.cost}, over the budget of $MAX_EXPRESSION_COST",
                    )
                } else {
                    documentCost += breakdown.cost
                }
            }
        }
    }

    // ---------------------------------------------------------------- properties

    /** The property rules of §7 and §8 that a field must satisfy. */
    private fun checkField(field: BlockDefinition, scope: Scope) {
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
        if (optionsFrom != null) checkOptionsFrom(field.name, optionsFrom)

        checkDeclaredType(field, scope)
    }

    /** Spec-4.26: the source must declare an array of objects. */
    private fun checkOptionsFrom(fieldName: String, attribute: Attribute) {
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

    /** A field's `value` must have the type the field declares (Spec-5.17). */
    private fun checkDeclaredType(field: BlockDefinition, scope: Scope) {
        val declared = typeOfReference(declaredTypeReference(field)) ?: return
        val value = valueExpression(field) ?: return
        val actual = TypeChecker(scope).typeOf(value)
        if (!actual.isKnown) return
        if (isAssignable(actual, declared)) return
        diagnostics += Diagnostic(
            "E-TYPE-02",
            "the value is '${actual.name.name.lowercase()}' but the field declares '${declared.name.name.lowercase()}'",
        )
    }

    /** An output path must name a field the form declares. */
    private fun checkOutput(statement: OutputStatement, scope: Scope, entity: String) {
        if (entity != "form") {
            diagnostics += Diagnostic(
                "E-BLOCK-01",
                "an 'output' block is not valid inside a '$entity'",
            )
            return
        }
        val seen = mutableSetOf<String>()
        for (entry in statement.entries) {
            val key = entry.path.joinToString(".")
            if (!seen.add(key)) {
                diagnostics += Diagnostic(
                    "E-CONFLICT-03",
                    "the output path '$key' appears more than once",
                )
            }
            val declaration = resolvePath(scope, entry.path)
            val kind = declaration?.kind
            if (declaration == null || kind == null || kind !in OUTPUT_KINDS) {
                diagnostics += Diagnostic(
                    "E-OUT-01",
                    "the output path '$key' does not resolve to a declared field",
                )
                continue
            }
            val declared = typeOfReference(declaration.type) ?: continue
            val output = typeOfReference(entry.type) ?: continue
            if (output.name != declared.name && !isAssignable(declared, output)) {
                diagnostics += Diagnostic(
                    "E-TYPE-02",
                    "the output path '$key' is declared '${output.name.name.lowercase()}' but the field is '${declared.name.name.lowercase()}'",
                )
            }
        }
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

    private fun declaredTypeReference(statement: BlockDefinition) =
        statement.body.statements.filterIsInstance<TypedAttribute>().firstOrNull()?.type

    private fun valueExpression(statement: BlockDefinition) =
        statement.body.statements.filterIsInstance<Attribute>()
            .firstOrNull { it.name == "value" }?.value

    private fun plain(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()

    private companion object {
        /** The kinds an output path may name. */
        val OUTPUT_KINDS = setOf(
            DeclarationKind.FIELD,
            DeclarationKind.CHOICE,
            DeclarationKind.REPEAT,
        )
    }
}
