package io.trugraph.formscript.engine

import io.trugraph.formscript.runtime.Value

/** The three stored axes of a field, plus its value and override source. */
enum class Content { EMPTY, VALUE, UNPARSED, FAILED }

/** Whether a field applies (Spec-5.8). */
enum class Applicability { APPLICABLE, INAPPLICABLE }

/** Where the value of a field came from. */
enum class OverrideSource { COMPUTED, MANUAL }

/** The runtime state of one field instance. */
data class FieldRuntime(
    val content: Content = Content.EMPTY,
    val touched: Boolean = false,
    val applicability: Applicability = Applicability.APPLICABLE,
    /** The value the field holds; the absence for an empty derived field. */
    val value: Value = Value.Unknown,
    /** The retained raw input of an `unparsed` field (Spec-5.6). */
    val raw: String? = null,
    val source: OverrideSource = OverrideSource.COMPUTED,
)

/** The runtime state of a form: the content, touched flag and applicability of every field. */
class RuntimeState {
    private val cells = mutableMapOf<String, MutableList<FieldRuntime>>()
    private val repeatCounts = mutableMapOf<String, Int>()
    private val holders = mutableMapOf<String, String>()
    private val shadow = mutableMapOf<String, Value>()

    fun cellCount(key: String): Int = cells[key]?.size ?: 0

    fun get(key: String, index: Int): FieldRuntime {
        val cell = cells[key] ?: return FieldRuntime()
        return cell.getOrNull(index) ?: FieldRuntime()
    }

    fun set(key: String, index: Int, runtime: FieldRuntime) {
        val cell = cells.getOrPut(key) { mutableListOf() }
        while (cell.size <= index) cell += FieldRuntime()
        cell[index] = runtime
    }

    /** Grows a cell to a count, keeping the values it already holds. */
    fun resize(key: String, count: Int) {
        val cell = cells.getOrPut(key) { mutableListOf() }
        while (cell.size < count) cell += FieldRuntime()
        while (cell.size > count) cell.removeAt(cell.size - 1)
    }

    /** Removes the elements at an index and shifts the rest down (Spec-7.11). */
    fun splice(key: String, index: Int, count: Int) {
        val cell = cells[key] ?: return
        cell.subList(index.coerceIn(0, cell.size), (index + count).coerceIn(0, cell.size)).clear()
    }

    /** Swaps two elements of a cell. */
    fun swap(key: String, left: Int, right: Int) {
        val cell = cells[key] ?: return
        if (left !in cell.indices || right !in cell.indices) return
        val first = cell[left]
        cell[left] = cell[right]
        cell[right] = first
    }

    fun keys(): Set<String> = cells.keys

    fun repeatCount(key: String): Int = repeatCounts[key] ?: 0

    fun setRepeatCount(key: String, count: Int) {
        repeatCounts[key] = count
    }

    fun repeatKeys(): Set<String> = repeatCounts.keys

    fun holderOf(relation: String): String? = holders[relation]

    fun setHolder(relation: String, member: String) {
        holders[relation] = member
    }

    fun holderEntries(): Map<String, String> = holders

    /** The retained value of an inapplicable field (Spec-8.4). */
    fun shadowOf(key: String, index: Int): Value {
        val retained = shadow["$key#$index"]
        if (retained != null) return retained
        val runtime = get(key, index)
        return if (runtime.content == Content.VALUE) runtime.value else Value.Unknown
    }

    fun retainShadow(key: String, index: Int, value: Value) {
        shadow["$key#$index"] = value
    }

    fun clearShadow(key: String, index: Int) {
        shadow.remove("$key#$index")
    }
}
