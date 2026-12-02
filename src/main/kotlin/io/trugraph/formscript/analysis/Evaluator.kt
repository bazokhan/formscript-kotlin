package io.trugraph.formscript.analysis

import io.trugraph.formscript.ast.ArrayExpression
import io.trugraph.formscript.ast.AbsenceTestExpression
import io.trugraph.formscript.ast.BinaryExpression
import io.trugraph.formscript.ast.BetweenExpression
import io.trugraph.formscript.ast.CallExpression
import io.trugraph.formscript.ast.ComprehensionExpression
import io.trugraph.formscript.ast.ConditionalExpression
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.IndexExpression
import io.trugraph.formscript.ast.IsLiteralExpression
import io.trugraph.formscript.ast.LiteralExpression
import io.trugraph.formscript.ast.LogicalExpression
import io.trugraph.formscript.ast.MatchesExpression
import io.trugraph.formscript.ast.ObjectExpression
import io.trugraph.formscript.ast.ReferenceExpression
import io.trugraph.formscript.ast.RuntimeExpression
import io.trugraph.formscript.ast.SelfExpression
import io.trugraph.formscript.ast.SelectorExpression
import io.trugraph.formscript.ast.TernaryExpression
import io.trugraph.formscript.ast.UnaryExpression
import io.trugraph.formscript.ast.WildcardExpression
import io.trugraph.formscript.ast.referencePath
import io.trugraph.formscript.lexer.Literal
import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.runtime.dominantAbsence
import io.trugraph.formscript.runtime.isAbsent
import io.trugraph.formscript.runtime.isEmptyValue
import io.trugraph.formscript.runtime.isError
import io.trugraph.formscript.runtime.isWhole
import io.trugraph.formscript.runtime.numericValue
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode

/**
 * The evaluator of §6: an expression in, a value out.
 *
 * The rules that shape it: expressions are total, so a failure yields the error value
 * rather than raising (Spec-6.2); a strict operation propagates absence (Spec-6.8);
 * and `and`, `or`, `!`, `? :` and `??` are the operators that do not (Spec-6.10,
 * Spec-6.11, Spec-6.12).
 */
class Evaluator(
    private val resolve: (List<String>) -> Value = { Value.Unknown },
    /**
     * Resolves a whole reference path, such as `group.member`.
     *
     * Null means that no such path exists, which tells a member access to read the
     * member of the value it names instead.
     */
    private val resolvePath: ((List<String>) -> Value?)? = null,
    private val resolveNamespace: (String, List<String>) -> Value = { _, _ -> Value.Unknown },
    private val subject: () -> Value = { Value.Unknown },
    private val position: () -> Int? = { null },
    private val context: BuiltinContext = BuiltinContext(),
) {

    /** The warnings the evaluation raised (Spec-6.18). */
    val diagnostics: MutableList<Diagnostic> = mutableListOf()

    fun evaluate(expression: Expression): Value = when (expression) {
        is LiteralExpression -> literalValue(expression.literal)
        is ReferenceExpression -> resolveScoped(expression.path)
        is RuntimeExpression -> if (expression.path.firstOrNull() == "this" && scopes.isNotEmpty()) {
            resolveScoped(expression.path)
        } else {
            resolveNamespace(expression.path.firstOrNull() ?: "", expression.path.drop(1))
        }
        is SelfExpression -> subject()
        is CallExpression -> call(expression.callee, expression.args)
        is SelectorExpression -> selector(expression.target, expression.name)
        is WildcardExpression -> wildcard(expression.target)
        is IndexExpression -> index(expression.target, expression.index)
        is UnaryExpression -> unary(expression)
        is BinaryExpression -> binary(expression)
        is LogicalExpression -> logical(expression.operator, expression.left, expression.right)
        is AbsenceTestExpression -> absenceTest(expression.subject, expression.test)
        is BetweenExpression -> between(expression)
        is MatchesExpression -> matches(expression)
        is TernaryExpression -> ternary(expression.condition, expression.then, expression.otherwise)
        is ConditionalExpression -> ternary(expression.condition, expression.then, expression.otherwise)
        is ArrayExpression -> Value.Items(expression.items.map { evaluate(it) })
        is ObjectExpression -> Value.Record(expression.entries.associate { it.name to evaluate(it.value) })
        is ComprehensionExpression -> comprehension(expression)
        is IsLiteralExpression -> literalValue(expression.literal)
    }

    // ---------------------------------------------------------------- literals

    private fun literalValue(literal: Literal): Value = when (literal) {
        is Literal.Text -> Value.Text(java.text.Normalizer.normalize(literal.value, java.text.Normalizer.Form.NFC))
        is Literal.Whole -> Value.Whole(literal.value)
        is Literal.Fraction -> Value.Fraction(literal.value)
        is Literal.Flag -> Value.Flag(literal.value)
        is Literal.NullValue -> Value.Unknown
        is Literal.InapplicableValue -> Value.Inapplicable
        // A date, datetime or duration literal is its own source text (Spec-6.56).
        is Literal.Span -> Value.Text(literal.text)
        is Literal.Moment -> Value.Text(literal.text)
        is Literal.Size -> Value.Failure
    }

    // ---------------------------------------------------------------- access

    private fun selector(target: Expression, name: String): Value {
        // A dotted path names a field when such a field exists (Spec-6.20): `group.member`
        // is the member of the group, not a member of the group's value.
        val path = referencePath(target)?.plus(name)
        val resolver = resolvePath
        if (path != null && resolver != null) {
            val resolved = resolver(path)
            if (resolved != null) return resolved
        }
        val value = evaluate(target)
        val absence = dominantAbsence(listOf(value))
        if (absence != null) return absence
        return when (value) {
            is Value.Record -> value.entries[name] ?: Value.Unknown
            // An array has no member named after one of the fields it holds
            // (Spec-6.55), so a path into a repeat reads nothing.
            is Value.Items -> Value.Unknown
            is Value.Moment -> Value.Unknown
            else -> Value.Failure
        }
    }

    private fun wildcard(target: Expression): Value {
        val value = evaluate(target)
        val absence = dominantAbsence(listOf(value))
        if (absence != null) return absence
        return when (value) {
            is Value.Record -> Value.Items(value.entries.values.toList())
            is Value.Items -> value
            else -> Value.Unknown
        }
    }

    private fun index(target: Expression, indexExpression: Expression): Value {
        val value = evaluate(target)
        val positionValue = evaluate(indexExpression)
        if (value === Value.Failure || positionValue === Value.Failure) return Value.Failure
        if (value === Value.Unknown || value === Value.Inapplicable) return value
        if (positionValue === Value.Unknown || positionValue === Value.Inapplicable) return positionValue
        val items = (value as? Value.Items)?.items ?: return Value.Failure
        val at = when (positionValue) {
            is Value.Whole -> positionValue.value
            is Value.Fraction -> {
                if (positionValue.value.stripTrailingZeros().scale() > 0) return Value.Failure
                positionValue.value.toBigInteger()
            }
            else -> return Value.Failure
        }
        val size = BigInteger.valueOf(items.size.toLong())
        val offset = if (at < BigInteger.ZERO) size + at else at
        if (offset < BigInteger.ZERO || offset >= size) return Value.Unknown
        return items[offset.toInt()]
    }

    // ---------------------------------------------------------------- operators

    private fun unary(expression: UnaryExpression): Value {
        val operand = evaluate(expression.operand)
        return when (expression.operator) {
            "!", "not" -> when (operand) {
                is Value.Flag -> Value.Flag(!operand.value)
                Value.Unknown, Value.Inapplicable, Value.Failure -> operand
                else -> Value.Failure
            }
            "-" -> {
                val absence = dominantAbsence(listOf(operand))
                if (absence != null) return absence
                when (operand) {
                    is Value.Whole -> Value.Whole(operand.value.negate())
                    is Value.Fraction -> Value.Fraction(operand.value.negate())
                    else -> Value.Failure
                }
            }
            else -> Value.Failure
        }
    }

    private fun binary(expression: BinaryExpression): Value {
        val left = evaluate(expression.left)
        val right = evaluate(expression.right)

        if (expression.operator == "??") return coalesce(left, right)

        val absence = dominantAbsence(listOf(left, right))
        if (absence != null) return absence

        return when (expression.operator) {
            "+" -> add(left, right)
            "-" -> arithmetic(left, right) { a, b, context -> a.subtract(b, context) }
            "*" -> arithmetic(left, right) { a, b, context -> a.multiply(b, context) }
            "/" -> divide(left, right)
            "%" -> remainder(left, right)
            "==" -> Value.Flag(strictEquals(left, right))
            "!=" -> Value.Flag(!strictEquals(left, right))
            "<", "<=", ">", ">=" -> compare(expression.operator, left, right)
            "in" -> membership(left, right)
            else -> Value.Failure
        }
    }

    private fun add(left: Value, right: Value): Value = when {
        left is Value.Text && right is Value.Text -> Value.Text(left.value + right.value)
        left is Value.Whole && right is Value.Whole -> Value.Whole(left.value + right.value)
        else -> {
            val a = numericValue(left) ?: return Value.Failure
            val b = numericValue(right) ?: return Value.Failure
            Value.Fraction(a.add(b, CONTEXT))
        }
    }

    private fun arithmetic(left: Value, right: Value, operation: (BigDecimal, BigDecimal, MathContext) -> BigDecimal): Value {
        if (left is Value.Whole && right is Value.Whole) {
            val result = operation(left.value.toBigDecimal(), right.value.toBigDecimal(), MathContext.UNLIMITED)
            return Value.Whole(result.toBigIntegerExact())
        }
        val a = numericValue(left) ?: return Value.Failure
        val b = numericValue(right) ?: return Value.Failure
        // Spec-5.28: a number is decimal128, so each result is correctly rounded half-even to 34 digits.
        return Value.Fraction(operation(a, b, CONTEXT))
    }

    private fun divide(left: Value, right: Value): Value {
        val a = numericValue(left) ?: return Value.Failure
        val b = numericValue(right) ?: return Value.Failure
        if (b.compareTo(BigDecimal.ZERO) == 0) return Value.Failure
        return Value.Fraction(a.divide(b, CONTEXT))
    }

    /** The truncated remainder: `a - b * trunc(a / b)` (Spec-5.30). */
    private fun remainder(left: Value, right: Value): Value {
        val a = numericValue(left) ?: return Value.Failure
        val b = numericValue(right) ?: return Value.Failure
        if (b.compareTo(BigDecimal.ZERO) == 0) return Value.Failure
        val truncated = a.divide(b, 0, RoundingMode.DOWN)
        val remainder = a.subtract(b.multiply(truncated))
        return if (isWhole(left) && isWhole(right)) {
            Value.Whole(remainder.toBigIntegerExact())
        } else {
            Value.Fraction(remainder)
        }
    }

    /** A strict ordered comparison: an absent operand makes the comparison absent. */
    private fun compare(operator: String, left: Value, right: Value): Value {
        val absence = dominantAbsence(listOf(left, right))
        if (absence != null) return absence
        if (left is Value.Text && right is Value.Text) {
            return Value.Flag(orderMatches(operator, compareScalars(left.value, right.value)))
        }
        val a = numericValue(left) ?: return Value.Failure
        val b = numericValue(right) ?: return Value.Failure
        val order = a.compareTo(b)
        return Value.Flag(orderMatches(operator, order))
    }

    /**
     * Strings order by the scalar values of their NFC forms (Spec-5.36).
     * `String.compareTo` compares UTF-16 units, which puts a supplementary character
     * before U+E000 to U+FFFF.
     */
    private fun compareScalars(left: String, right: String): Int {
        val a = java.text.Normalizer.normalize(left, java.text.Normalizer.Form.NFC).codePoints().toArray()
        val b = java.text.Normalizer.normalize(right, java.text.Normalizer.Form.NFC).codePoints().toArray()
        for (index in 0 until minOf(a.size, b.size)) {
            if (a[index] != b[index]) return if (a[index] < b[index]) -1 else 1
        }
        return a.size.compareTo(b.size)
    }

    private fun orderMatches(operator: String, order: Int): Boolean = when (operator) {
        "<" -> order < 0
        "<=" -> order <= 0
        ">" -> order > 0
        ">=" -> order >= 0
        else -> false
    }

    /** Structural equality (Spec-6.5). */
    private fun strictEquals(left: Value, right: Value): Boolean = when {
        left is Value.Whole && right is Value.Fraction ->
            left.value.toBigDecimal().compareTo(right.value) == 0
        left is Value.Fraction && right is Value.Whole ->
            left.value.compareTo(right.value.toBigDecimal()) == 0
        left is Value.Whole && right is Value.Whole -> left.value == right.value
        left is Value.Fraction && right is Value.Fraction -> left.value.compareTo(right.value) == 0
        left is Value.Text && right is Value.Text -> left.value == right.value
        left is Value.Flag && right is Value.Flag -> left.value == right.value
        left is Value.Items && right is Value.Items ->
            left.items.size == right.items.size && left.items.indices.all { strictEquals(left.items[it], right.items[it]) }
        left is Value.Record && right is Value.Record ->
            left.entries.keys == right.entries.keys &&
                left.entries.all { (key, value) -> strictEquals(value, right.entries.getValue(key)) }
        else -> false
    }

    private fun membership(left: Value, right: Value): Value {
        val items = (right as? Value.Items)?.items ?: return Value.Failure
        if (items.isEmpty()) return Value.Flag(false)
        var result: Value = Value.Flag(false)
        for (item in items) {
            result = logical("or", result, Value.Flag(strictEquals(left, item)))
            if (result is Value.Flag && result.value) return result
        }
        return result
    }

    /** Kleene's three-valued logic (Spec-6.12). */
    private fun logical(operator: String, leftExpression: Expression, rightExpression: Expression): Value =
        logical(operator, evaluate(leftExpression), evaluate(rightExpression))

    private fun logical(operator: String, left: Value, right: Value): Value {
        val a = truthOf(left)
        val b = truthOf(right)
        val result = if (operator == "and") {
            // `false` wins over everything, then the error, then the absences.
            if (a == Value.Flag(false) || b == Value.Flag(false)) Value.Flag(false)
            else if (a === Value.Failure || b === Value.Failure) Value.Failure
            else dominantAbsence(listOf(a, b)) ?: Value.Flag(true)
        } else {
            // `true` wins over everything, then the error, then the absences.
            if (a == Value.Flag(true) || b == Value.Flag(true)) Value.Flag(true)
            else if (a === Value.Failure || b === Value.Failure) Value.Failure
            else dominantAbsence(listOf(a, b)) ?: Value.Flag(false)
        }
        // An error absorbed by a dominant operand leaves the value unaffected,
        // and the failure is reported (Spec-6.18).
        if (result !== Value.Failure && (a === Value.Failure || b === Value.Failure)) {
            diagnostics += Diagnostic(
                "W-EVAL-01",
                "an error value was absorbed by a dominant operand",
                "warning",
            )
        }
        return result
    }

    /**
     * The truth of a value (Spec-6.12).
     *
     * Only a boolean is a truth: a value that is not a boolean is the error value, so
     * that a stray operand is not silently read as `false`.
     */
    private fun truthOf(value: Value): Value = when (value) {
        is Value.Flag -> value
        Value.Unknown -> Value.Unknown
        Value.Inapplicable -> Value.Inapplicable
        Value.Failure -> Value.Failure
        else -> Value.Failure
    }

    /** `a ?? b` (Spec-6.11). */
    private fun coalesce(left: Value, right: Value): Value {
        if (isError(left)) return Value.Failure
        if (isAbsent(left) || isEmptyValue(left)) return right
        return left
    }

    private fun ternary(conditionExpression: Expression, thenExpression: Expression, elseExpression: Expression): Value {
        val condition = evaluate(conditionExpression)
        return when (condition) {
            is Value.Flag -> if (condition.value) evaluate(thenExpression) else evaluate(elseExpression)
            else -> condition
        }
    }

    private fun absenceTest(subjectExpression: Expression, test: String): Value {
        val subject = evaluate(subjectExpression)
        if (isError(subject)) return Value.Failure
        return when (test) {
            "known" -> Value.Flag(!isAbsent(subject))
            "unknown" -> Value.Flag(subject === Value.Unknown)
            "absent" -> Value.Flag(isAbsent(subject))
            "inapplicable" -> Value.Flag(subject === Value.Inapplicable)
            "empty" -> Value.Flag(isEmptyValue(subject))
            else -> Value.Failure
        }
    }

    private fun between(expression: BetweenExpression): Value {
        val subject = evaluate(expression.subject)
        val lower = evaluate(expression.lower)
        val upper = evaluate(expression.upper)
        val above = compare(">=", subject, lower)
        val below = compare("<=", subject, upper)
        return logical("and", above, below)
    }

    private fun matches(expression: MatchesExpression): Value {
        val subject = evaluate(expression.subject)
        val pattern = evaluate(expression.pattern)
        val absence = dominantAbsence(listOf(subject, pattern))
        if (absence != null) return absence
        val text = (subject as? Value.Text)?.value ?: return Value.Failure
        val regex = (pattern as? Value.Text)?.value ?: return Value.Failure
        return try {
            Value.Flag(PatternDialect.compile(regex).matches(PatternDialect.normalize(text)))
        } catch (error: io.trugraph.formscript.regex.PatternException) {
            Value.Flag(false)
        }
    }

    // ---------------------------------------------------------------- comprehensions

    private fun comprehension(expression: ComprehensionExpression): Value {
        val source = evaluate(expression.source)
        val absence = dominantAbsence(listOf(source))
        if (absence != null) return absence
        val items = (source as? Value.Items)?.items ?: return Value.Failure

        return when (expression.head) {
            "map" -> Value.Items(items.map { evaluateScoped(expression, it, it) })
            "filter" -> Value.Items(items.filter { evaluateScoped(expression, it, it) == Value.Flag(true) })
            "count" -> Value.Whole(BigInteger.valueOf(items.count { evaluateScoped(expression, it, it) == Value.Flag(true) }.toLong()))
            "any" -> items.fold<Value, Value>(Value.Flag(false)) { acc, item ->
                logical("or", acc, evaluateScoped(expression, item, item))
            }
            "all" -> items.fold<Value, Value>(Value.Flag(true)) { acc, item ->
                logical("and", acc, evaluateScoped(expression, item, item))
            }
            "sum" -> {
                var total: Value = Value.Whole(BigInteger.ZERO)
                for (item in items) {
                    val body = evaluateScoped(expression, item, item)
                    val missing = dominantAbsence(listOf(body))
                    if (missing != null) return missing
                    total = add(total, body)
                }
                total
            }
            "reduce" -> {
                var accumulator = expression.accumulator?.let { evaluate(it) } ?: Value.Whole(BigInteger.ZERO)
                for (item in items) {
                    accumulator = evaluateScoped(expression, item, accumulator)
                }
                accumulator
            }
            else -> Value.Failure
        }
    }

    /** The names a comprehension binds, innermost last: its variable, and `$this` (Spec-6.41). */
    private val scopes = mutableListOf<Map<String, Value>>()

    /** Evaluates a comprehension body with the bound name and `$this` in scope. */
    private fun evaluateScoped(expression: ComprehensionExpression, element: Value, bound: Value): Value {
        scopes.add(mapOf(expression.variable to bound, "this" to element))
        try {
            return evaluate(expression.body)
        } finally {
            scopes.removeAt(scopes.size - 1)
        }
    }

    /** A reference, read through the names a comprehension binds before the form's own. */
    private fun resolveScoped(path: List<String>): Value {
        val head = path.firstOrNull()
        if (head != null) {
            for (scope in scopes.asReversed()) {
                val bound = scope[head] ?: continue
                return if (path.size == 1) bound else member(bound, path.drop(1))
            }
        }
        return resolve(path)
    }

    /** A member of the element a comprehension binds: `row.price` reads the `price` of `row`. */
    private fun member(base: Value, names: List<String>): Value {
        var current = base
        for (name in names) {
            if (current == Value.Unknown || current == Value.Inapplicable || current == Value.Failure) return current
            val record = current as? Value.Record ?: return Value.Failure
            current = record.entries[name] ?: return Value.Unknown
        }
        return current
    }

    // ---------------------------------------------------------------- builtins

    private fun call(name: String, arguments: List<Expression>): Value {
        if (name == "position") {
            val at = position()
            return if (at == null) Value.Failure else Value.Whole(BigInteger.valueOf(at.toLong()))
        }
        val values = arguments.map { evaluate(it) }
        return BuiltinsImplementation.call(name, values, context)
    }

    companion object {
        /** The arithmetic of the profile: 34 digits, round-half-even (Spec-5.28). */
        val CONTEXT: MathContext = MathContext(34, RoundingMode.HALF_EVEN)
    }
}
