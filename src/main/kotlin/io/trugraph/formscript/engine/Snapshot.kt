package io.trugraph.formscript.engine

import io.trugraph.formscript.analysis.BuiltinsImplementation.canonicalDecimal
import io.trugraph.formscript.analysis.Calendar
import io.trugraph.formscript.ast.ScalarType
import io.trugraph.formscript.ast.TypeReference
import io.trugraph.formscript.runtime.Value
import java.math.BigDecimal
import java.math.BigInteger

/** The state of one field instance, as a snapshot records it (Spec-8.25). */
data class SnapshotField(
    val path: String,
    val index: Int,
    val content: Content,
    val touched: Boolean,
    val applicability: Applicability,
    val source: OverrideSource,
    val value: Any?,
)

/** The held member of a relation (Spec-8.16). */
data class RelationSnapshot(val name: String, val held: String)

/** The number of elements a repeat holds (Spec-7.11). */
data class RepeatSnapshot(val path: String, val count: Int)

/**
 * A snapshot of a form (Spec-8.24).
 *
 * A snapshot is the state of a form at a moment: every field, every relation and
 * every repeat, together with the document version and the profile it was taken
 * under, so that a form can be restored on another platform (Spec-8.26).
 */
data class FormSnapshot(
    val version: String,
    val profile: String,
    val page: String? = null,
    val fields: List<SnapshotField>,
    val relations: List<RelationSnapshot>,
    val repeats: List<RepeatSnapshot>,
)

/**
 * The value a host reads (Spec-5.8, Spec-8.25).
 *
 * A value of the field's declared type: an `integer` or a `number` is a
 * `BigDecimal`, exact and not rounded, and the canonical decimal text of
 * Spec-4.36 belongs to the serialisation, which is [serialisedValue]. The two are
 * kept apart because a host that reads a value and does arithmetic on it must not
 * have to parse, and a wire form that is text must not leak into the data plane.
 */
fun snapshotValue(value: Value): Any? = when (value) {
    is Value.Text -> value.value
    is Value.Whole -> value.value.toBigDecimal()
    is Value.Fraction -> value.value
    is Value.Flag -> value.value
    is Value.Items -> value.items.map { if (it === Value.Inapplicable) null else snapshotValue(it) }
    is Value.Record -> buildMap {
        for ((key, item) in value.entries) {
            if (item !== Value.Inapplicable) put(key, snapshotValue(item))
        }
    }
    // Spec-4.46: a moment is a value the runtime computed, and it is serialised
    // in UTC with exactly three fractional digits. A date that was entered as
    // text is a `Value.Text`, and keeps its text.
    is Value.Moment -> {
        val instant = Calendar.instant(value.text)
        if (instant == null) value.text else Calendar.instantText(instant)
    }
    Value.Unknown -> null
    Value.Inapplicable -> null
    Value.Failure -> null
}

/**
 * Restores a value to the data plane, using the field's declared type.
 *
 * A number that was written as text becomes a number again, and a date becomes a
 * date; anything the type does not pin down keeps the shape it had.
 */
fun restoreValue(value: Any?, type: TypeReference?): Value {
    if (value == null) return Value.Unknown
    val name = (type as? ScalarType)?.name
    if ((name == "number" || name == "integer") && (value is String || value is BigDecimal)) {
        val number = when (value) {
            is BigDecimal -> value
            is String -> value.toBigDecimalOrNull() ?: return Value.Unknown
            else -> return Value.Unknown
        }
        if (name == "integer") {
            val whole = runCatching { number.toBigIntegerExact() }.getOrNull() ?: return Value.Unknown
            return Value.Whole(whole)
        }
        return Value.Fraction(number)
    }
    if ((name == "date" || name == "datetime") && value is String) {
        // A date or a datetime keeps the text it was entered as (Spec-4.46): the
        // data plane holds the text, and a restore must give back the state it
        // describes (Spec-8.28), so the text is not turned into a moment here.
        return Value.Text(value)
    }
    return valueFromJson(value)
}

/**
 * The form a value takes in a document (Spec-4.36, Spec-8.26).
 *
 * A number is written in its canonical decimal form, a date in its ISO 8601 form,
 * and an absence as `null`. This is the wire form and only the wire form: the
 * value a host reads is [snapshotValue].
 */
fun serialisedValue(value: Any?): Any? = when (value) {
    is BigDecimal -> canonicalDecimal(value)
    is List<*> -> value.map { serialisedValue(it) }
    is Map<*, *> -> {
        val out = LinkedHashMap<String, Any?>()
        for ((key, item) in value) out[key as String] = serialisedValue(item)
        out
    }
    else -> value
}

/** The data-plane value of a JSON value. */
private fun valueFromJson(value: Any?): Value = when (value) {
    null -> Value.Unknown
    is String -> Value.Text(value)
    is Boolean -> Value.Flag(value)
    is BigDecimal -> Value.Fraction(value)
    is BigInteger -> Value.Whole(value)
    is Int -> Value.Whole(BigInteger.valueOf(value.toLong()))
    is Long -> Value.Whole(BigInteger.valueOf(value))
    is Double -> Value.Fraction(BigDecimal.valueOf(value))
    is List<*> -> Value.Items(value.map { valueFromJson(it) })
    is Map<*, *> -> Value.Record(value.entries.associate { (key, item) -> key.toString() to valueFromJson(item) })
    else -> Value.Unknown
}
