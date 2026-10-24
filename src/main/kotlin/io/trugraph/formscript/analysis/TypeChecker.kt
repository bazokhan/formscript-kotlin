package io.trugraph.formscript.analysis

import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.IsLiteralExpression
import io.trugraph.formscript.ast.LiteralExpression
import io.trugraph.formscript.lexer.Literal
import io.trugraph.formscript.runtime.StaticType
import io.trugraph.formscript.runtime.describeType
import io.trugraph.formscript.runtime.isAssignable
import io.trugraph.formscript.runtime.isNumeric
import io.trugraph.formscript.runtime.isTemporal
import io.trugraph.formscript.runtime.isTextual

/** A diagnostic the analyzer reports. */
data class Diagnostic(val code: String, val message: String, val severity: String = "error")

/**
 * The static type checker of §5 and §6.2.
 *
 * It answers three questions: what type does an expression have, does an expression
 * use an operator on operand types it is not defined for, and does a name refer to
 * something that exists. A name the scope cannot resolve is `any` (Spec-5.21); the
 * reference to an undeclared field is reported as `E-REF-01`.
 */
class TypeChecker(
    private val scope: Scope? = null,
) {

    val diagnostics = mutableListOf<Diagnostic>()

    /** The static type of an expression. */
    fun typeOf(expression: Expression): StaticType = when (expression) {
        is LiteralExpression -> literalType(expression.literal)
        is io.trugraph.formscript.ast.ReferenceExpression -> resolveType(expression.path) ?: StaticType.ANY
        is io.trugraph.formscript.ast.RuntimeExpression -> StaticType.ANY
        is io.trugraph.formscript.ast.SelfExpression -> StaticType.ANY
        is io.trugraph.formscript.ast.CallExpression ->
            Builtins.find(expression.callee)?.result ?: StaticType.ANY
        is io.trugraph.formscript.ast.SelectorExpression -> {
            val target = typeOf(expression.target)
            target.members[expression.name] ?: StaticType.ANY
        }
        is io.trugraph.formscript.ast.WildcardExpression -> StaticType.ARRAY
        is io.trugraph.formscript.ast.IndexExpression -> {
            val target = typeOf(expression.target)
            if (target.name == StaticType.ARRAY.name) target.element ?: StaticType.ANY else StaticType.ANY
        }
        is io.trugraph.formscript.ast.UnaryExpression -> when (expression.operator) {
            "!", "not" -> StaticType.BOOLEAN
            else -> typeOf(expression.operand)
        }
        is io.trugraph.formscript.ast.BinaryExpression -> binaryType(expression)
        is io.trugraph.formscript.ast.LogicalExpression -> StaticType.BOOLEAN
        is io.trugraph.formscript.ast.AbsenceTestExpression -> StaticType.BOOLEAN
        is io.trugraph.formscript.ast.BetweenExpression -> StaticType.BOOLEAN
        is io.trugraph.formscript.ast.MatchesExpression -> StaticType.BOOLEAN
        is io.trugraph.formscript.ast.TernaryExpression -> typeOf(expression.then)
        is io.trugraph.formscript.ast.ConditionalExpression -> typeOf(expression.then)
        is io.trugraph.formscript.ast.ArrayExpression -> StaticType.ARRAY
        is io.trugraph.formscript.ast.ObjectExpression -> StaticType.OBJECT
        is io.trugraph.formscript.ast.ComprehensionExpression -> when (expression.head) {
            "map", "filter" -> StaticType.ARRAY
            "count" -> StaticType.INTEGER
            "sum" -> StaticType.NUMBER
            "any", "all" -> StaticType.BOOLEAN
            else -> StaticType.ANY
        }
        is IsLiteralExpression -> StaticType.ANY
    }

    private fun literalType(literal: Literal): StaticType = when (literal) {
        is Literal.Text -> StaticType.STRING
        is Literal.Whole -> StaticType.INTEGER
        is Literal.Fraction -> StaticType.NUMBER
        is Literal.Flag -> StaticType.BOOLEAN
        is Literal.Span -> StaticType.DURATION
        is Literal.Moment -> if (literal.datetime) StaticType.DATETIME else StaticType.DATE
        is Literal.NullValue, is Literal.InapplicableValue -> StaticType.ANY
        is Literal.Size -> StaticType.ANY
    }

    /** The type a reference names, when the scope knows it. */
    private fun resolveType(path: List<String>): StaticType? {
        val current = scope ?: return null
        val declaration = resolvePath(current, path) ?: return null
        return typeOfReference(declaration.type)
    }

    private fun binaryType(expression: io.trugraph.formscript.ast.BinaryExpression): StaticType {
        val left = typeOf(expression.left)
        val right = typeOf(expression.right)
        return when (expression.operator) {
            "+" -> when {
                left.name == right.name && left.name == StaticType.INTEGER.name -> StaticType.INTEGER
                isNumeric(left) && isNumeric(right) -> StaticType.NUMBER
                isTextual(left) && isTextual(right) -> StaticType.STRING
                else -> StaticType.ANY
            }
            "-", "*", "%" -> when {
                left.name == right.name && left.name == StaticType.INTEGER.name -> StaticType.INTEGER
                isNumeric(left) && isNumeric(right) -> StaticType.NUMBER
                else -> StaticType.ANY
            }
            "/" -> if (isNumeric(left) && isNumeric(right)) StaticType.NUMBER else StaticType.ANY
            "==", "!=", "<", "<=", ">", ">=", "in" -> StaticType.BOOLEAN
            else -> StaticType.ANY
        }
    }

    /** Checks an expression and everything inside it. */
    fun check(expression: Expression, bindings: Map<String, Scope?> = emptyMap()) {
        checkReference(expression, bindings)
        when (expression) {
            is io.trugraph.formscript.ast.BinaryExpression -> {
                check(expression.left, bindings)
                check(expression.right, bindings)
                checkBinary(expression)
            }
            is io.trugraph.formscript.ast.LogicalExpression -> {
                check(expression.left, bindings)
                check(expression.right, bindings)
            }
            is io.trugraph.formscript.ast.UnaryExpression -> check(expression.operand, bindings)
            is io.trugraph.formscript.ast.SelectorExpression -> check(expression.target, bindings)
            is io.trugraph.formscript.ast.WildcardExpression -> check(expression.target, bindings)
            is io.trugraph.formscript.ast.IndexExpression -> {
                check(expression.target, bindings)
                check(expression.index, bindings)
            }
            is io.trugraph.formscript.ast.AbsenceTestExpression -> check(expression.subject, bindings)
            is io.trugraph.formscript.ast.BetweenExpression -> {
                check(expression.subject, bindings)
                check(expression.lower, bindings)
                check(expression.upper, bindings)
            }
            is io.trugraph.formscript.ast.MatchesExpression -> {
                check(expression.subject, bindings)
                check(expression.pattern, bindings)
            }
            is io.trugraph.formscript.ast.TernaryExpression -> {
                check(expression.condition, bindings)
                check(expression.then, bindings)
                check(expression.otherwise, bindings)
            }
            is io.trugraph.formscript.ast.ConditionalExpression -> {
                check(expression.condition, bindings)
                check(expression.then, bindings)
                check(expression.otherwise, bindings)
            }
            is io.trugraph.formscript.ast.ArrayExpression -> expression.items.forEach { check(it, bindings) }
            is io.trugraph.formscript.ast.ObjectExpression ->
                expression.entries.forEach { check(it.value, bindings) }
            is io.trugraph.formscript.ast.CallExpression -> {
                expression.args.forEach { check(it, bindings) }
                checkCall(expression)
            }
            is io.trugraph.formscript.ast.ComprehensionExpression -> {
                check(expression.source, bindings)
                val inner = bindings + (expression.variable to elementScope(expression.source))
                check(expression.body, inner)
                expression.accumulator?.let { check(it, inner) }
            }
            is IsLiteralExpression -> check(expression.subject, bindings)
            else -> Unit
        }
    }

    /** The scope of the elements a comprehension iterates, when it is known. */
    private fun elementScope(source: Expression): Scope? {
        val path = referencePath(source) ?: return null
        val declaration = resolvePath(scope ?: return null, path) ?: return null
        return declaration.scope
    }

    /** A name must refer to something that exists. */
    private fun checkReference(expression: Expression, bindings: Map<String, Scope?>) {
        val path = referencePath(expression) ?: return
        val head = path.firstOrNull() ?: return
        if (bindings.containsKey(head)) return
        val current = scope ?: return
        if (resolvePath(current, path) == null) {
            report("E-REF-01", "unknown reference '${path.joinToString(".")}'")
        }
    }

    private fun checkBinary(expression: io.trugraph.formscript.ast.BinaryExpression) {
        val left = typeOf(expression.left)
        val right = typeOf(expression.right)

        if (expression.operator == "==" || expression.operator == "!=") {
            if (isAbsenceLiteral(expression.left) || isAbsenceLiteral(expression.right)) {
                report(
                    "E-TYPE-07",
                    "an absence cannot be compared with '${expression.operator}'; use 'is known' or 'is unknown'",
                )
            }
            return
        }

        if (!left.isKnown || !right.isKnown) return

        when (expression.operator) {
            "<", "<=", ">", ">=" -> {
                val comparable = (isNumeric(left) && isNumeric(right)) ||
                    (isTextual(left) && isTextual(right)) ||
                    (left.name == right.name && isTemporal(left))
                if (!comparable) {
                    report(
                        "E-TYPE-01",
                        "'${expression.operator}' is not defined for '${describeType(left)}' and '${describeType(right)}'",
                    )
                }
            }
            "+" -> {
                val numeric = isNumeric(left) && isNumeric(right)
                val textual = isTextual(left) && isTextual(right)
                if (!numeric && !textual) {
                    report(
                        "E-TYPE-01",
                        "'+' is not defined for '${describeType(left)}' and '${describeType(right)}'",
                    )
                }
            }
            "-", "*", "/", "%" -> {
                if (!isNumeric(left) || !isNumeric(right)) {
                    report(
                        "E-TYPE-01",
                        "'${expression.operator}' is not defined for '${describeType(left)}' and '${describeType(right)}'",
                    )
                }
            }
            "and", "or" -> {
                if (!isAssignable(left, StaticType.BOOLEAN) || !isAssignable(right, StaticType.BOOLEAN)) {
                    report(
                        "E-TYPE-01",
                        "'${expression.operator}' is not defined for '${describeType(left)}' and '${describeType(right)}'",
                    )
                }
            }
            "in" -> {
                if (right.name != StaticType.ARRAY.name) {
                    report("E-TYPE-01", "'in' requires an array on the right, but this is '${describeType(right)}'")
                }
            }
        }
    }

    private fun checkCall(expression: io.trugraph.formscript.ast.CallExpression) {
        val spec = Builtins.find(expression.callee)
        if (spec == null) {
            val known = scope != null && resolvePath(scope, listOf(expression.callee)) != null
            if (!known) report("E-TYPE-06", "unknown function '${expression.callee}'")
            return
        }
        if (!spec.accepts(expression.args.size)) {
            report(
                "E-TYPE-05",
                "'${expression.callee}' takes ${arityText(spec)} but is given ${expression.args.size}",
            )
            return
        }
        if (spec.parameters.isEmpty()) return
        expression.args.forEachIndexed { index, argument ->
            val parameter = spec.parameters.getOrNull(index) ?: return@forEachIndexed
            val argumentType = typeOf(argument)
            if (argumentType.isKnown && !isAssignable(argumentType, parameter)) {
                report(
                    "E-TYPE-03",
                    "the argument of '${expression.callee}' is '${describeType(argumentType)}', which is not '${describeType(parameter)}'",
                )
            }
        }
    }

    private fun arityText(spec: BuiltinSpec): String = when {
        spec.maximum == null -> "at least ${spec.minimum} arguments"
        spec.minimum == spec.maximum -> "${spec.minimum} arguments"
        else -> "between ${spec.minimum} and ${spec.maximum} arguments"
    }

    private fun report(code: String, message: String) {
        diagnostics += Diagnostic(code, message)
    }

    private companion object {
        /** Whether the expression is literally an absence (Spec-5.24). */
        fun isAbsenceLiteral(expression: Expression): Boolean = when (expression) {
            is LiteralExpression -> expression.literal is Literal.NullValue || expression.literal is Literal.InapplicableValue
            else -> false
        }
    }
}
