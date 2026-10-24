package io.trugraph.formscript.runtime

import java.math.BigDecimal
import java.math.BigInteger

/** A value of the data plane, as §5 defines it. */
sealed interface Value {
    data class Text(val value: String) : Value

    /** An `integer`: exact, signed 64-bit (Spec-5.28). */
    data class Whole(val value: BigInteger) : Value

    /** A `number`: an exact decimal (Spec-5.28). */
    data class Fraction(val value: BigDecimal) : Value

    data class Flag(val value: Boolean) : Value

    data class Items(val items: List<Value>) : Value

    data class Record(val entries: Map<String, Value>) : Value

    /** A `duration`, kept in its source form until the calendar builtins arrive. */
    data class Span(val text: String) : Value

    /** A `date` or `datetime`, kept in its source form. */
    data class Moment(val text: String, val datetime: Boolean = false) : Value

    /** `null`: the question applies and has no answer (Spec-5.5). */
    data object Unknown : Value

    /** `inapplicable`: the question does not apply here (Spec-5.5). */
    data object Inapplicable : Value

    /** The error value (Spec-6.1). */
    data object Failure : Value
}

/** Whether the value is one of the two absences. */
fun isAbsent(value: Value): Boolean = value === Value.Unknown || value === Value.Inapplicable

fun isError(value: Value): Boolean = value === Value.Failure

/**
 * Whether the value is empty in the sense of Spec-6.28.
 *
 * Both absences are empty: a question that does not apply holds nothing.
 */
fun isEmptyValue(value: Value): Boolean = when (value) {
    is Value.Unknown, is Value.Inapplicable -> true
    is Value.Text -> value.value.isEmpty()
    is Value.Items -> value.items.isEmpty()
    else -> false
}

/**
 * The absence that dominates the others (Spec-5.23): `inapplicable` over `null`.
 *
 * The error value is not an absence; it dominates in a separate step (Spec-6.9).
 */
fun dominantAbsence(values: List<Value>): Value? {
    if (values.any { isError(it) }) return Value.Failure
    if (values.any { it === Value.Inapplicable }) return Value.Inapplicable
    if (values.any { it === Value.Unknown }) return Value.Unknown
    return null
}

/** The numeric value of a number or an integer, or null when the value is not numeric. */
fun numericValue(value: Value): BigDecimal? = when (value) {
    is Value.Whole -> value.value.toBigDecimal()
    is Value.Fraction -> value.value
    else -> null
}

/** Whether the value is an integer rather than a decimal number. */
fun isWhole(value: Value): Boolean = value is Value.Whole

/** A short description of a value, for a failure message. */
fun describeValue(value: Value): String = when (value) {
    is Value.Text -> "\"${value.value}\""
    is Value.Whole -> value.value.toString()
    is Value.Fraction -> value.value.toString()
    is Value.Flag -> value.value.toString()
    is Value.Items -> "[]"
    is Value.Record -> "{}"
    is Value.Span -> value.text
    is Value.Moment -> value.text
    Value.Unknown -> "null"
    Value.Inapplicable -> "inapplicable"
    Value.Failure -> "the error value"
}

/**
 * Structural equality (Spec-6.5): arrays compare element-wise, and an integer equals
 * the decimal number of the same value.
 */
fun valuesEqual(left: Value, right: Value): Boolean = when {
    left === Value.Unknown && right === Value.Unknown -> true
    left === Value.Inapplicable && right === Value.Inapplicable -> true
    left === Value.Failure && right === Value.Failure -> true
    left is Value.Whole && right is Value.Fraction ->
        left.value.toBigDecimal().compareTo(right.value) == 0
    left is Value.Fraction && right is Value.Whole ->
        left.value.compareTo(right.value.toBigDecimal()) == 0
    left is Value.Whole && right is Value.Whole -> left.value == right.value
    left is Value.Fraction && right is Value.Fraction -> left.value.compareTo(right.value) == 0
    left is Value.Text && right is Value.Text -> left.value == right.value
    left is Value.Flag && right is Value.Flag -> left.value == right.value
    left is Value.Moment && right is Value.Moment -> {
        val leftInstant = instantOfMoment(left.text)
        val rightInstant = instantOfMoment(right.text)
        if (leftInstant == null || rightInstant == null) left.text == right.text
        else leftInstant == rightInstant
    }
    left is Value.Span && right is Value.Span -> left.text == right.text
    left is Value.Items && right is Value.Items ->
        left.items.size == right.items.size && left.items.indices.all { valuesEqual(left.items[it], right.items[it]) }
    left is Value.Record && right is Value.Record ->
        left.entries.keys == right.entries.keys &&
            left.entries.all { (key, value) -> valuesEqual(value, right.entries.getValue(key)) }
    else -> false
}
