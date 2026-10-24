package io.trugraph.formscript.analysis

import io.trugraph.formscript.runtime.StaticType

/**
 * The signature of a builtin: how many arguments it takes and what it returns.
 *
 * The names and the arities are those of §6.4. The parameter types are `any` for the
 * builtins whose parameters the checker does not pin down yet.
 */
data class BuiltinSpec(
    val name: String,
    val minimum: Int,
    val maximum: Int?,
    val result: StaticType,
    val parameters: List<StaticType> = emptyList(),
) {
    fun accepts(count: Int): Boolean = count >= minimum && (maximum == null || count <= maximum)
}

/** The builtins of §6.4. */
object Builtins {

    val ALL: Map<String, BuiltinSpec> = listOf(
        BuiltinSpec("toString", 1, 1, StaticType.STRING, listOf(StaticType.ANY)),
        BuiltinSpec("toNumber", 1, 1, StaticType.NUMBER, listOf(StaticType.ANY)),
        BuiltinSpec("toBoolean", 1, 1, StaticType.BOOLEAN, listOf(StaticType.ANY)),
        BuiltinSpec("toDate", 1, 1, StaticType.DATE, listOf(StaticType.ANY)),
        BuiltinSpec("typeOf", 1, 1, StaticType.STRING, listOf(StaticType.ANY)),
        BuiltinSpec("isEmpty", 1, 1, StaticType.BOOLEAN, listOf(StaticType.ANY)),
        BuiltinSpec("isUnknown", 1, 1, StaticType.BOOLEAN, listOf(StaticType.ANY)),
        BuiltinSpec("isInapplicable", 1, 1, StaticType.BOOLEAN, listOf(StaticType.ANY)),
        BuiltinSpec("isAbsent", 1, 1, StaticType.BOOLEAN, listOf(StaticType.ANY)),
        BuiltinSpec("isKnown", 1, 1, StaticType.BOOLEAN, listOf(StaticType.ANY)),
        BuiltinSpec("len", 1, 1, StaticType.INTEGER, listOf(StaticType.STRING)),
        BuiltinSpec("graphemeLen", 1, 1, StaticType.INTEGER, listOf(StaticType.STRING)),
        BuiltinSpec("lower", 1, 1, StaticType.STRING, listOf(StaticType.STRING)),
        BuiltinSpec("upper", 1, 1, StaticType.STRING, listOf(StaticType.STRING)),
        BuiltinSpec("trim", 1, 1, StaticType.STRING, listOf(StaticType.STRING)),
        BuiltinSpec("contains", 2, 2, StaticType.BOOLEAN, listOf(StaticType.STRING, StaticType.STRING)),
        BuiltinSpec("startsWith", 2, 2, StaticType.BOOLEAN, listOf(StaticType.STRING, StaticType.STRING)),
        BuiltinSpec("endsWith", 2, 2, StaticType.BOOLEAN, listOf(StaticType.STRING, StaticType.STRING)),
        BuiltinSpec("replace", 3, 3, StaticType.STRING, listOf(StaticType.STRING, StaticType.STRING, StaticType.STRING)),
        BuiltinSpec("substring", 2, 3, StaticType.STRING, listOf(StaticType.STRING, StaticType.INTEGER)),
        BuiltinSpec("indexOf", 2, 2, StaticType.INTEGER, listOf(StaticType.STRING, StaticType.STRING)),
        BuiltinSpec("split", 2, 2, StaticType.ARRAY, listOf(StaticType.STRING, StaticType.STRING)),
        BuiltinSpec("join", 2, 2, StaticType.STRING, listOf(StaticType.ARRAY, StaticType.STRING)),
        BuiltinSpec("matches", 2, 2, StaticType.BOOLEAN, listOf(StaticType.STRING, StaticType.STRING)),
        BuiltinSpec("slugify", 1, 1, StaticType.STRING, listOf(StaticType.STRING)),
        BuiltinSpec("abs", 1, 1, StaticType.NUMBER, listOf(StaticType.NUMBER)),
        BuiltinSpec("ceil", 1, 1, StaticType.NUMBER, listOf(StaticType.NUMBER)),
        BuiltinSpec("floor", 1, 1, StaticType.NUMBER, listOf(StaticType.NUMBER)),
        BuiltinSpec("round", 1, 3, StaticType.NUMBER, listOf(StaticType.NUMBER)),
        BuiltinSpec("min", 2, 2, StaticType.NUMBER, listOf(StaticType.NUMBER, StaticType.NUMBER)),
        BuiltinSpec("max", 2, 2, StaticType.NUMBER, listOf(StaticType.NUMBER, StaticType.NUMBER)),
        BuiltinSpec("avg", 1, 1, StaticType.NUMBER, listOf(StaticType.ARRAY)),
        BuiltinSpec("clamp", 3, 3, StaticType.NUMBER, listOf(StaticType.NUMBER, StaticType.NUMBER, StaticType.NUMBER)),
        BuiltinSpec("pmt", 3, 3, StaticType.NUMBER, listOf(StaticType.NUMBER, StaticType.INTEGER, StaticType.NUMBER)),
        BuiltinSpec("now", 0, 0, StaticType.DATETIME),
        BuiltinSpec("today", 0, 0, StaticType.DATE),
        BuiltinSpec("dateAdd", 3, 3, StaticType.DATE, listOf(StaticType.DATE, StaticType.INTEGER, StaticType.STRING)),
        BuiltinSpec("dateDiff", 3, 3, StaticType.INTEGER, listOf(StaticType.DATE, StaticType.DATE, StaticType.STRING)),
        BuiltinSpec("year", 1, 1, StaticType.INTEGER, listOf(StaticType.DATE)),
        BuiltinSpec("month", 1, 1, StaticType.INTEGER, listOf(StaticType.DATE)),
        BuiltinSpec("day", 1, 1, StaticType.INTEGER, listOf(StaticType.DATE)),
        BuiltinSpec("weekday", 1, 1, StaticType.INTEGER, listOf(StaticType.DATE)),
        BuiltinSpec("isBefore", 2, 2, StaticType.BOOLEAN, listOf(StaticType.DATE, StaticType.DATE)),
        BuiltinSpec("isAfter", 2, 2, StaticType.BOOLEAN, listOf(StaticType.DATE, StaticType.DATE)),
        BuiltinSpec("age", 1, 1, StaticType.INTEGER, listOf(StaticType.DATE)),
        BuiltinSpec("first", 1, 1, StaticType.ANY, listOf(StaticType.ARRAY)),
        BuiltinSpec("last", 1, 1, StaticType.ANY, listOf(StaticType.ARRAY)),
        BuiltinSpec("sort", 1, 1, StaticType.ARRAY, listOf(StaticType.ARRAY)),
        BuiltinSpec("unique", 1, 1, StaticType.ARRAY, listOf(StaticType.ARRAY)),
        BuiltinSpec("flatten", 1, 1, StaticType.ARRAY, listOf(StaticType.ARRAY)),
        BuiltinSpec("take", 2, 2, StaticType.ARRAY, listOf(StaticType.ARRAY, StaticType.INTEGER)),
        BuiltinSpec("skip", 2, 2, StaticType.ARRAY, listOf(StaticType.ARRAY, StaticType.INTEGER)),
        BuiltinSpec("minOf", 1, 1, StaticType.ANY, listOf(StaticType.ARRAY)),
        BuiltinSpec("maxOf", 1, 1, StaticType.ANY, listOf(StaticType.ARRAY)),
        BuiltinSpec("count", 1, 1, StaticType.INTEGER, listOf(StaticType.ARRAY)),
        BuiltinSpec("sum", 1, 1, StaticType.NUMBER, listOf(StaticType.ARRAY)),
        BuiltinSpec("filledFields", 0, 0, StaticType.ARRAY),
        BuiltinSpec("isActive", 1, 1, StaticType.BOOLEAN, listOf(StaticType.ANY)),
        BuiltinSpec("shadow", 1, 1, StaticType.ANY, listOf(StaticType.ANY)),
        BuiltinSpec("isOverridden", 1, 1, StaticType.BOOLEAN, listOf(StaticType.ANY)),
        BuiltinSpec("position", 0, 0, StaticType.INTEGER),
        BuiltinSpec("t", 1, null, StaticType.DISPLAY, listOf(StaticType.STRING)),
        BuiltinSpec("formatDate", 2, 2, StaticType.DISPLAY, listOf(StaticType.ANY, StaticType.STRING)),
        BuiltinSpec("formatMoney", 2, 2, StaticType.DISPLAY, listOf(StaticType.NUMBER, StaticType.STRING)),
        BuiltinSpec("coalesce", 1, null, StaticType.ANY, listOf(StaticType.ANY)),
        BuiltinSpec("ifNull", 2, 2, StaticType.ANY, listOf(StaticType.ANY, StaticType.ANY)),
        BuiltinSpec("iif", 3, 3, StaticType.ANY, listOf(StaticType.BOOLEAN, StaticType.ANY, StaticType.ANY)),
        BuiltinSpec("orDefault", 2, 2, StaticType.ANY, listOf(StaticType.ANY, StaticType.ANY)),
    ).associateBy { it.name }

    fun find(name: String): BuiltinSpec? = ALL[name]
}
