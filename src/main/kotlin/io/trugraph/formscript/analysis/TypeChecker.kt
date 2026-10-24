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
 * It answers two questions: what type does an expression have, and does an expression
 * use an operator on operand types it is not defined for. The names it cannot resolve
 * are `any` (Spec-5.21); the reference to an undeclared field is the symbol table's
 * business, not this checker's.
 */
class TypeChecker(
    private val resolve: (List<String>) -> StaticType? = { null },
) {

    val diagnostics = mutableListOf<Diagnostic>()

    /** The static type of an expression. */
    fun typeOf(expression: Expression): StaticType = when (expression) {
        is LiteralExpression -> literalType(expression.literal)
        is io.trugraph.formscript.ast.ReferenceExpression -> resolve(expression.path) ?: StaticType.ANY
        is io.trugraph.formscript.ast.RuntimeExpression -> StaticType.ANY
        is io.trugraph.formscript.ast.SelfExpression -> StaticType.ANY
        is io.trugraph.formscript.ast.CallExpression ->
            Builtins.find(expression.callee)?.result ?: StaticType.ANY
        is io.trugraph.formscript.ast.SelectorExpression -> StaticType.ANY
        is io.trugraph.formscript.ast.WildcardExpression -> StaticType.ARRAY
        is io.trugraph.formscript.ast.IndexExpression -> StaticType.ANY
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
    fun check(expression: Expression) {
        when (expression) {
            is io.trugraph.formscript.ast.BinaryExpression -> {
                check(expression.left)
                check(expression.right)
                checkBinary(expression)
            }
            is io.trugraph.formscript.ast.LogicalExpression -> {
                check(expression.left)
                check(expression.right)
            }
            is io.trugraph.formscript.ast.UnaryExpression -> check(expression.operand)
            is io.trugraph.formscript.ast.SelectorExpression -> check(expression.target)
            is io.trugraph.formscript.ast.WildcardExpression -> check(expression.target)
            is io.trugraph.formscript.ast.IndexExpression -> {
                check(expression.target)
                check(expression.index)
            }
            is io.trugraph.formscript.ast.AbsenceTestExpression -> check(expression.subject)
            is io.trugraph.formscript.ast.BetweenExpression -> {
                check(expression.subject)
                check(expression.lower)
                check(expression.upper)
            }
            is io.trugraph.formscript.ast.MatchesExpression -> {
                check(expression.subject)
                check(expression.pattern)
            }
            is io.trugraph.formscript.ast.TernaryExpression -> {
                check(expression.condition)
                check(expression.then)
                check(expression.otherwise)
            }
            is io.trugraph.formscript.ast.ConditionalExpression -> {
                check(expression.condition)
                check(expression.then)
                check(expression.otherwise)
            }
            is io.trugraph.formscript.ast.ArrayExpression -> expression.items.forEach { check(it) }
            is io.trugraph.formscript.ast.ObjectExpression -> expression.entries.forEach { check(it.value) }
            is io.trugraph.formscript.ast.CallExpression -> {
                expression.args.forEach { check(it) }
                checkCall(expression)
            }
            is io.trugraph.formscript.ast.ComprehensionExpression -> {
                check(expression.source)
                check(expression.body)
                expression.accumulator?.let { check(it) }
            }
            else -> Unit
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
            report("E-TYPE-06", "unknown function '${expression.callee}'")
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
