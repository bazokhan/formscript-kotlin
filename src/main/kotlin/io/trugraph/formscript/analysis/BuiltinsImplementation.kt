package io.trugraph.formscript.analysis

import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.runtime.dominantAbsence
import io.trugraph.formscript.runtime.isAbsent
import io.trugraph.formscript.runtime.isEmptyValue
import io.trugraph.formscript.runtime.isError
import io.trugraph.formscript.runtime.numericValue
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

/**
 * What the builtins that read the state of the transaction need.
 *
 * The clock is an explicit input (Spec-5.41): a runtime that answers `now()`
 * differently from another runtime is answering a different question.
 */
data class BuiltinContext(
    /** The timestamp of the current transaction. */
    val now: () -> Instant = { Instant.EPOCH },
    /** The text catalogue of the form, for `t` (Spec-6.36). */
    val text: ((String, List<String>) -> String?)? = null,
    /** The paths of the fields that hold a value (Spec-6.37). */
    val filledFields: () -> List<String> = { emptyList() },
    /** Whether the field at a path is active (Spec-6.38). */
    val isActive: (List<String>) -> Boolean = { true },
    /** The retained value of an inactive field (Spec-8.4). */
    val shadow: (List<String>) -> Value = { Value.Unknown },
    /** Whether the field at a path was set by the user (Spec-8.22). */
    val isOverridden: (List<String>) -> Boolean = { false },
)

/**
 * The builtins of §6.4 that this runtime implements.
 *
 * The ones that are not here are the form-state builtins: they need the engine's
 * field state, which this front end does not have yet. `NOT_IMPLEMENTED` names
 * them, so that what is missing is written down rather than hidden.
 */
object BuiltinsImplementation {

    val NOT_IMPLEMENTED = emptySet<String>()

    /**
     * The builtins that handle absence themselves (Spec-6.28).
     *
     * Every other builtin is strict (Spec-6.8): an error operand wins, and an absent
     * operand yields absence rather than an error.
     */
    private val ABSENCE_AWARE = setOf(
        "isEmpty",
        "isUnknown",
        "isInapplicable",
        "isAbsent",
        "isKnown",
        "typeOf",
        "coalesce",
        "ifNull",
        "iif",
        "orDefault",
        "filledFields",
        "isActive",
        "shadow",
        "isOverridden",
        "count",
        "t",
        "formatDate",
        "formatMoney",
    )

    fun call(name: String, arguments: List<Value>, context: BuiltinContext = BuiltinContext()): Value {
        if (name in NOT_IMPLEMENTED) return Value.Failure
        if (name !in ABSENCE_AWARE) {
            val absent = dominantAbsence(arguments)
            if (absent != null) return absent
        }
        return when (name) {
            "isEmpty" -> presence(arguments[0]) { isEmptyValue(it) }
            "isKnown" -> presence(arguments[0]) { !isAbsent(it) }
            "isUnknown" -> presence(arguments[0]) { it === Value.Unknown }
            "isInapplicable" -> presence(arguments[0]) { it === Value.Inapplicable }
            "isAbsent" -> presence(arguments[0]) { isAbsent(it) }

            "typeOf" -> if (isError(arguments[0])) Value.Failure else Value.Text(typeName(arguments[0]))
            "toString" -> toString(arguments[0])
            "toNumber" -> toNumber(arguments[0])
            "toBoolean" -> toBoolean(arguments[0])
            "toDate" -> toDate(arguments[0])

            "len" -> string(arguments[0]) { Value.Whole(BigInteger.valueOf(it.codePointCount(0, it.length).toLong())) }
            "graphemeLen" -> string(arguments[0]) { Value.Whole(BigInteger.valueOf(graphemeCount(it).toLong())) }
            "lower" -> string(arguments[0]) { Value.Text(it.lowercase(Locale.ROOT)) }
            "upper" -> string(arguments[0]) { Value.Text(it.uppercase(Locale.ROOT)) }
            "trim" -> string(arguments[0]) { Value.Text(it.trim { character -> character.isWhitespace() }) }
            "slugify" -> string(arguments[0]) { Value.Text(slugify(it)) }
            "contains" -> twoStrings(arguments) { subject, sub -> Value.Flag(subject.contains(sub)) }
            "startsWith" -> twoStrings(arguments) { subject, sub -> Value.Flag(subject.startsWith(sub)) }
            "endsWith" -> twoStrings(arguments) { subject, sub -> Value.Flag(subject.endsWith(sub)) }
            "matches" -> twoStrings(arguments) { subject, pattern ->
                try {
                    Value.Flag(PatternDialect.compile(pattern).matches(PatternDialect.normalize(subject)))
                } catch (error: io.trugraph.formscript.regex.PatternException) {
                    Value.Failure
                }
            }
            "replace" -> {
                val subject = (arguments[0] as? Value.Text)?.value ?: return Value.Failure
                val from = (arguments[1] as? Value.Text)?.value ?: return Value.Failure
                val to = (arguments[2] as? Value.Text)?.value ?: return Value.Failure
                Value.Text(subject.replace(from, to))
            }
            "substring" -> substring(arguments)
            "indexOf" -> {
                val subject = (arguments[0] as? Value.Text)?.value ?: return Value.Failure
                val sub = (arguments[1] as? Value.Text)?.value ?: return Value.Failure
                val at = subject.indexOf(sub)
                if (at < 0) Value.Whole(BigInteger.valueOf(-1))
                else Value.Whole(BigInteger.valueOf(subject.substring(0, at).codePointCount(0, at).toLong()))
            }
            "split" -> {
                val subject = (arguments[0] as? Value.Text)?.value ?: return Value.Failure
                val separator = (arguments[1] as? Value.Text)?.value ?: return Value.Failure
                Value.Items(subject.split(separator).map { Value.Text(it) })
            }
            "join" -> {
                val items = (arguments[0] as? Value.Items)?.items ?: return Value.Failure
                val separator = (arguments[1] as? Value.Text)?.value ?: return Value.Failure
                Value.Text(items.joinToString(separator) { (it as? Value.Text)?.value ?: "" })
            }

            "abs" -> number(arguments[0]) { it.abs() }
            "ceil" -> number(arguments[0]) { it.setScale(0, RoundingMode.CEILING) }
            "floor" -> number(arguments[0]) { it.setScale(0, RoundingMode.FLOOR) }
            "round" -> round(arguments)
            "min" -> pair(arguments) { a, b -> if (a.compareTo(b) <= 0) a else b }
            "max" -> pair(arguments) { a, b -> if (a.compareTo(b) >= 0) a else b }
            "clamp" -> {
                val value = numericValue(arguments[0]) ?: return Value.Failure
                val low = numericValue(arguments[1]) ?: return Value.Failure
                val high = numericValue(arguments[2]) ?: return Value.Failure
                Value.Fraction(value.max(low).min(high))
            }
            "avg" -> average(arguments[0])
            "pmt" -> payment(arguments)

            "first" -> collection(arguments[0]) { Value.Items(it.take(1)) }
            "last" -> collection(arguments[0]) { Value.Items(it.takeLast(1)) }
            "sort" -> collection(arguments[0]) { Value.Items(it.sortedBy { sortable(it) }) }
            "unique" -> collection(arguments[0]) { Value.Items(it.distinct()) }
            "flatten" -> collection(arguments[0]) { Value.Items(it.flatMap { item -> (item as? Value.Items)?.items ?: listOf(item) }) }
            "take" -> {
                val items = (arguments[0] as? Value.Items)?.items ?: return Value.Failure
                val count = (arguments[1] as? Value.Whole)?.value ?: return Value.Failure
                Value.Items(items.take(count.toInt().coerceAtLeast(0)))
            }
            "skip" -> {
                val items = (arguments[0] as? Value.Items)?.items ?: return Value.Failure
                val count = (arguments[1] as? Value.Whole)?.value ?: return Value.Failure
                Value.Items(items.drop(count.toInt().coerceAtLeast(0)))
            }
            "minOf" -> collection(arguments[0]) { items ->
                if (items.isEmpty()) Value.Failure else Value.Items(listOf(items.minByOrNull { sortable(it) }!!))
            }
            "maxOf" -> collection(arguments[0]) { items ->
                if (items.isEmpty()) Value.Failure else Value.Items(listOf(items.maxByOrNull { sortable(it) }!!))
            }
            // Spec-6.28: an absent collection has no elements.
            "count" -> {
                val value = arguments[0]
                if (isAbsent(value)) Value.Whole(BigInteger.ZERO)
                else collection(value) { items -> Value.Whole(BigInteger.valueOf(items.size.toLong())) }
            }
            "sum" -> collection(arguments[0]) { items -> sumOf(items) }

            "coalesce" -> {
                for (argument in arguments) {
                    if (isError(argument)) continue
                    if (isAbsent(argument) || isEmptyValue(argument)) continue
                    return argument
                }
                Value.Unknown
            }
            "ifNull" -> {
                val first = arguments[0]
                if (isError(first) || isAbsent(first) || isEmptyValue(first)) arguments[1] else first
            }
            "iif" -> {
                val condition = arguments[0]
                when (condition) {
                    is Value.Flag -> if (condition.value) arguments[1] else arguments[2]
                    else -> condition
                }
            }
            "orDefault" -> {
                val first = arguments[0]
                if (isError(first) || isAbsent(first)) arguments[1] else first
            }

            "now" -> Value.Moment(Calendar.textOf(context.now(), true), true)
            "today" -> Value.Moment(Calendar.textOf(context.now(), false), false)
            "dateAdd" -> dateAdd(arguments)
            "dateDiff" -> dateDiff(arguments)
            "year" -> moment(arguments[0]) { it.atZone(ZoneOffset.UTC).year.toLong() }
            "month" -> moment(arguments[0]) { it.atZone(ZoneOffset.UTC).monthValue.toLong() }
            "day" -> moment(arguments[0]) { it.atZone(ZoneOffset.UTC).dayOfMonth.toLong() }
            "weekday" -> moment(arguments[0]) { (it.atZone(ZoneOffset.UTC).dayOfWeek.value % 7).toLong() }
            "isBefore" -> twoMoments(arguments) { left, right -> Value.Flag(left.isBefore(right)) }
            "isAfter" -> twoMoments(arguments) { left, right -> Value.Flag(left.isAfter(right)) }
            "age" -> age(arguments[0], context)

            "t" -> text(arguments, context)
            // Spec-6.28: the presentation builtins format an absent argument as the empty string.
            "formatDate" -> {
                if (isAbsent(arguments[0]) || isAbsent(arguments[1])) Value.Text("") else formatDate(arguments)
            }
            "formatMoney" -> {
                if (isAbsent(arguments[0]) || isAbsent(arguments[1])) Value.Text("") else formatMoney(arguments)
            }

            "filledFields" -> Value.Items(context.filledFields().map { Value.Text(it) })
            "isActive" -> Value.Flag(context.isActive(pathArgument(arguments)))
            "shadow" -> context.shadow(pathArgument(arguments))
            "isOverridden" -> Value.Flag(context.isOverridden(pathArgument(arguments)))

            else -> Value.Failure
        }
    }

    /** The path a form-state builtin names: an array of path segments. */
    private fun pathArgument(arguments: List<Value>): List<String> {
        val items = (arguments.getOrNull(0) as? Value.Items)?.items ?: return emptyList()
        return items.mapNotNull { (it as? Value.Text)?.value }
    }

    // ---------------------------------------------------------------- helpers

    private fun presence(value: Value, predicate: (Value) -> Boolean): Value =
        if (isError(value)) Value.Failure else Value.Flag(predicate(value))

    private fun string(value: Value, operation: (String) -> Value): Value {
        val absence = absenceOf(value)
        if (absence != null) return absence
        val text = (value as? Value.Text)?.value ?: return Value.Failure
        return operation(text)
    }

    private fun twoStrings(arguments: List<Value>, operation: (String, String) -> Value): Value {
        val subject = arguments[0]
        val pattern = arguments[1]
        val absence = absenceOf(subject) ?: absenceOf(pattern)
        if (absence != null) return absence
        val text = (subject as? Value.Text)?.value ?: return Value.Failure
        val other = (pattern as? Value.Text)?.value ?: return Value.Failure
        return operation(text, other)
    }

    private fun number(value: Value, operation: (BigDecimal) -> BigDecimal): Value {
        val absence = absenceOf(value)
        if (absence != null) return absence
        val number = numericValue(value) ?: return Value.Failure
        return Value.Fraction(operation(number))
    }

    private fun pair(arguments: List<Value>, operation: (BigDecimal, BigDecimal) -> BigDecimal): Value {
        val left = numericValue(arguments[0]) ?: return Value.Failure
        val right = numericValue(arguments[1]) ?: return Value.Failure
        return Value.Fraction(operation(left, right))
    }

    private fun collection(value: Value, operation: (List<Value>) -> Value): Value {
        val absence = absenceOf(value)
        if (absence != null) return absence
        val items = (value as? Value.Items)?.items ?: return Value.Failure
        return operation(items)
    }

    private fun absenceOf(value: Value): Value? = when {
        isError(value) -> Value.Failure
        value === Value.Inapplicable -> Value.Inapplicable
        value === Value.Unknown -> Value.Unknown
        else -> null
    }

    // ---------------------------------------------------------------- calendar

    /** A date or datetime, as an instant in UTC. */
    private fun moment(value: Value, operation: (Instant) -> Long): Value {
        val absence = absenceOf(value)
        if (absence != null) return absence
        val instant = Calendar.instantOf(value) ?: return Value.Failure
        return Value.Whole(BigInteger.valueOf(operation(instant)))
    }

    private fun twoMoments(arguments: List<Value>, operation: (Instant, Instant) -> Value): Value {
        val left = Calendar.instantOf(arguments[0]) ?: return Value.Failure
        val right = Calendar.instantOf(arguments[1]) ?: return Value.Failure
        return operation(left, right)
    }

    private fun toDate(value: Value): Value {
        val absence = absenceOf(value)
        if (absence != null) return absence
        val instant = Calendar.instantOf(value) ?: return Value.Failure
        val datetime = value is Value.Moment && value.datetime
        return Value.Moment(Calendar.textOf(instant, datetime), datetime)
    }

    /** Spec-5.38: months and years are added first, the day is clamped. */
    private fun dateAdd(arguments: List<Value>): Value {
        val base = Calendar.instantOf(arguments[0]) ?: return Value.Failure
        val amount = numericValue(arguments[1]) ?: return Value.Failure
        val unit = (arguments[2] as? Value.Text)?.value ?: return Value.Failure
        val moved = Calendar.add(base, amount.toLong(), unit) ?: return Value.Failure
        val datetime = (arguments[0] as? Value.Moment)?.datetime == true
        return Value.Moment(Calendar.textOf(moved, datetime), datetime)
    }

    private fun dateDiff(arguments: List<Value>): Value {
        val from = Calendar.instantOf(arguments[0]) ?: return Value.Failure
        val to = Calendar.instantOf(arguments[1]) ?: return Value.Failure
        val unit = (arguments[2] as? Value.Text)?.value ?: return Value.Failure
        val count = Calendar.difference(from, to, unit) ?: return Value.Failure
        return Value.Whole(BigInteger.valueOf(count))
    }

    /** Spec-5.46: the age in whole calendar years. */
    private fun age(value: Value, context: BuiltinContext): Value {
        val absence = absenceOf(value)
        if (absence != null) return absence
        val birth = Calendar.instantOf(value) ?: return Value.Failure
        val today = context.now().atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant()
        return Value.Whole(BigInteger.valueOf(Calendar.ageInYears(birth, today).toLong()))
    }

    // ---------------------------------------------------------------- presentation

    /** Spec-6.36: the text catalogue of the form. */
    private fun text(arguments: List<Value>, context: BuiltinContext): Value {
        val key = (arguments[0] as? Value.Text)?.value ?: return Value.Failure
        val substitutions = arguments.drop(1).map { argument ->
            if (isAbsent(argument)) "" else displayText(argument)
        }
        val found = context.text?.invoke(key, substitutions) ?: return Value.Text("")
        return Value.Text(found)
    }

    private fun displayText(value: Value): String = when (value) {
        is Value.Text -> value.value
        is Value.Whole -> canonicalDecimal(value.value.toBigDecimal())
        is Value.Fraction -> canonicalDecimal(value.value)
        is Value.Flag -> value.value.toString()
        is Value.Moment -> value.text
        else -> ""
    }

    /** The pattern vocabulary of the presentation plane: the fields of §12.9. */
    private fun formatDate(arguments: List<Value>): Value {
        val instant = Calendar.instantOf(arguments[0]) ?: return Value.Failure
        val pattern = (arguments[1] as? Value.Text)?.value ?: return Value.Failure
        val moment = instant.atZone(ZoneOffset.UTC)
        val months = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December",
        )
        fun pad(value: Long, width: Int = 2): String = value.toString().padStart(width, '0')
        val formatted = pattern
            .replace("yyyy", pad(moment.year.toLong(), 4))
            .replace("MMMM", months[moment.monthValue - 1])
            .replace("MMM", months[moment.monthValue - 1].take(3))
            .replace("MM", pad(moment.monthValue.toLong()))
            .replace("dd", pad(moment.dayOfMonth.toLong()))
            .replace("HH", pad(moment.hour.toLong()))
            .replace("mm", pad(moment.minute.toLong()))
            .replace("ss", pad(moment.second.toLong()))
        return Value.Text(formatted)
    }

    private fun formatMoney(arguments: List<Value>): Value {
        val amount = numericValue(arguments[0]) ?: return Value.Failure
        val currency = (arguments[1] as? Value.Text)?.value ?: return Value.Failure
        return Value.Text(money(amount, currency))
    }

    private fun money(amount: BigDecimal, currency: String): String = try {
        val format = java.text.NumberFormat.getCurrencyInstance(Locale.US)
        format.currency = java.util.Currency.getInstance(currency)
        format.format(amount)
    } catch (error: IllegalArgumentException) {
        "$currency ${amount.setScale(2, java.math.RoundingMode.HALF_EVEN).toPlainString()}"
    }

    /** The number of grapheme clusters in a string (Spec-5.35). */
    private fun graphemeCount(text: String): Int {
        val iterator = java.text.BreakIterator.getCharacterInstance(Locale.ROOT)
        iterator.setText(text)
        var count = 0
        while (iterator.next() != java.text.BreakIterator.DONE) count += 1
        return count
    }

    private fun substring(arguments: List<Value>): Value {
        val subject = (arguments[0] as? Value.Text)?.value ?: return Value.Failure
        val start = (arguments[1] as? Value.Whole)?.value?.toInt() ?: return Value.Failure
        if (start < 0) return Value.Failure
        val codePoints = subject.codePoints().toArray()
        if (start > codePoints.size) return Value.Failure
        val length = if (arguments.size > 2) {
            (arguments[2] as? Value.Whole)?.value?.toInt() ?: return Value.Failure
        } else {
            codePoints.size - start
        }
        if (length < 0 || start + length > codePoints.size) return Value.Failure
        val end = start + length
        return Value.Text(String(codePoints, start, end - start))
    }

    private fun round(arguments: List<Value>): Value {
        val value = numericValue(arguments[0]) ?: return Value.Failure
        val places = if (arguments.size > 1) {
            (arguments[1] as? Value.Whole)?.value?.toInt() ?: return Value.Failure
        } else {
            0
        }
        return Value.Fraction(value.setScale(places, RoundingMode.HALF_UP))
    }

    /** The sum of a collection: the identity of the empty collection is zero. */
    private fun sumOf(items: List<Value>): Value {
        var total: Value = Value.Whole(BigInteger.ZERO)
        for (item in items) {
            total = when {
                total is Value.Whole && item is Value.Whole -> Value.Whole(total.value + item.value)
                else -> {
                    val a = numericValue(total) ?: return Value.Failure
                    val b = numericValue(item) ?: return Value.Failure
                    Value.Fraction(a.add(b, Evaluator.CONTEXT))
                }
            }
        }
        return total
    }

    private fun average(value: Value): Value {        val items = (value as? Value.Items)?.items ?: return Value.Failure
        if (items.isEmpty()) return Value.Failure
        var total = BigDecimal.ZERO
        for (item in items) {
            val number = numericValue(item) ?: return Value.Failure
            total = total.add(number, Evaluator.CONTEXT)
        }
        return Value.Fraction(total.divide(BigDecimal.valueOf(items.size.toLong()), Evaluator.CONTEXT))
    }

    private fun payment(arguments: List<Value>): Value {
        val rate = numericValue(arguments[0]) ?: return Value.Failure
        val periods = (arguments[1] as? Value.Whole)?.value ?: return Value.Failure
        val principal = numericValue(arguments[2]) ?: return Value.Failure
        if (periods <= BigInteger.ZERO) return Value.Failure
        val count = periods.toInt()
        val payment = if (rate.compareTo(BigDecimal.ZERO) == 0) {
            principal.divide(BigDecimal.valueOf(count.toLong()), Evaluator.CONTEXT)
        } else {
            val growth = BigDecimal.ONE.add(rate).pow(count, Evaluator.CONTEXT)
            principal.multiply(rate, Evaluator.CONTEXT)
                .divide(BigDecimal.ONE.subtract(BigDecimal.ONE.divide(growth, Evaluator.CONTEXT)), Evaluator.CONTEXT)
        }
        return Value.Fraction(payment)
    }

    private fun typeName(value: Value): String = when (value) {
        is Value.Text -> "string"
        is Value.Whole -> "integer"
        is Value.Fraction -> if (value.value.stripTrailingZeros().scale() <= 0) "integer" else "number"
        is Value.Flag -> "boolean"
        is Value.Items -> "array"
        is Value.Record -> "object"
        is Value.Moment -> "date"
        Value.Unknown -> "null"
        Value.Inapplicable -> "inapplicable"
        Value.Failure -> "error"
    }

    private fun toString(value: Value): Value = when (value) {
        // `toString` is strict: an absent argument yields absence (Spec-6.8).
        Value.Unknown -> Value.Unknown
        Value.Inapplicable -> Value.Inapplicable
        Value.Failure -> Value.Failure
        is Value.Text -> value
        is Value.Whole -> Value.Text(canonicalDecimal(value.value.toBigDecimal()))
        is Value.Fraction -> Value.Text(canonicalDecimal(value.value))
        is Value.Flag -> Value.Text(value.value.toString())
        is Value.Moment -> {
            val instant = Calendar.instant(value.text)
            Value.Text(if (instant == null) value.text else Calendar.instantText(instant))
        }
        is Value.Items -> Value.Text(
            "[" + value.items.joinToString(", ") { toString(it).let { (it as Value.Text).value } } + "]",
        )
        is Value.Record -> Value.Text(
            "{" + value.entries.entries.joinToString(", ") {
                "${it.key}: ${toString(it.value).let { (it as Value.Text).value }}"
            } + "}",
        )
    }

    private fun toNumber(value: Value): Value = when (value) {
        is Value.Whole -> value
        is Value.Fraction -> value
        is Value.Text -> {
            val text = value.value.trim()
            if (text.matches(NUMBER_PATTERN)) {
                try {
                    Value.Fraction(BigDecimal(text))
                } catch (error: NumberFormatException) {
                    Value.Failure
                }
            } else {
                Value.Failure
            }
        }
        else -> Value.Failure
    }

    private fun toBoolean(value: Value): Value = when (value) {
        is Value.Flag -> value
        is Value.Text -> when (value.value.trim().lowercase(Locale.ROOT)) {
            "true" -> Value.Flag(true)
            "false" -> Value.Flag(false)
            else -> Value.Failure
        }
        else -> Value.Failure
    }

    private fun sortable(value: Value): String = when (value) {
        is Value.Text -> value.value
        is Value.Whole -> value.value.toString()
        is Value.Fraction -> value.value.toString()
        is Value.Flag -> value.value.toString()
        else -> ""
    }

    /** Spec-5.32: the canonical decimal form of a number. */
    fun canonicalDecimal(value: BigDecimal): String {
        if (value.compareTo(BigDecimal.ZERO) == 0) return "0"
        val sign = if (value.signum() < 0) "-" else ""
        val stripped = value.stripTrailingZeros()
        val digits = stripped.unscaledValue().abs().toString()
        val scale = stripped.scale()
        val adjusted = digits.length - 1 - scale
        return if (adjusted in -6..20) {
            val body = when {
                scale <= 0 -> digits + "0".repeat(-scale)
                scale >= digits.length -> "0." + "0".repeat(scale - digits.length) + digits
                else -> digits.substring(0, digits.length - scale) + "." + digits.substring(digits.length - scale)
            }
            sign + body
        } else {
            val mantissa = if (digits.length == 1) digits else digits[0] + "." + digits.substring(1)
            sign + mantissa + "E" + (if (adjusted >= 0) "+" else "-") + kotlin.math.abs(adjusted)
        }
    }

    /** Spec-5.37: the slug form of a string. */
    private fun slugify(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
        val withoutMarks = decomposed.filter { character ->
            Character.getType(character) != Character.NON_SPACING_MARK.toInt()
        }
        val lowered = withoutMarks.lowercase(Locale.ROOT)
        val slug = StringBuilder()
        var inRun = false
        for (character in lowered) {
            if (character in 'a'..'z' || character in '0'..'9') {
                slug.append(character)
                inRun = true
            } else if (inRun) {
                slug.append('-')
                inRun = false
            }
        }
        return slug.toString().trim('-')
    }

    private val NUMBER_PATTERN = Regex("^-?\\d+(\\.\\d+)?$")
}
