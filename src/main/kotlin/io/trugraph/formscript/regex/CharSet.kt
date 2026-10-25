package io.trugraph.formscript.regex

/**
 * A set of Unicode scalar values.
 *
 * The set is a list of disjoint ranges plus an optional predicate. The predicate is how
 * the Unicode property classes are held: no finite list of ranges can name them.
 */
class CharSet private constructor(
    private val ranges: IntArray,
    private val extra: ((Int) -> Boolean)?,
) {

    /** Whether the scalar value is in the set. */
    fun matches(codePoint: Int): Boolean {
        if (contains(codePoint)) return true
        return extra?.invoke(codePoint) == true
    }

    private fun contains(codePoint: Int): Boolean {
        var low = 0
        var high = ranges.size / 2 - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val start = ranges[middle * 2]
            if (codePoint < start) {
                high = middle - 1
            } else {
                val end = ranges[middle * 2 + 1]
                if (codePoint > end) low = middle + 1 else return true
            }
        }
        return false
    }

    /** The union of two sets. */
    fun union(other: CharSet): CharSet = CharSet(merge(ranges, other.ranges), or(extra, other.extra))

    /** The complement of the set over the whole range of scalar values. */
    fun complement(): CharSet = CharSet(
        invert(ranges),
        extra?.let { predicate -> { codePoint: Int -> !predicate(codePoint) } },
    )

    override fun toString(): String = "CharSet(${ranges.size / 2} ranges)"

    companion object {

        /** The highest Unicode scalar value. */
        const val MAX: Int = 0x10FFFF

        /** The empty set. */
        val EMPTY: CharSet = CharSet(IntArray(0), null)

        /** The set of every scalar value. */
        val ALL: CharSet = CharSet(intArrayOf(0, MAX), null)

        /** The set of one scalar value. */
        fun of(codePoint: Int): CharSet = CharSet(intArrayOf(codePoint, codePoint), null)

        /** The set of a range of scalar values. */
        fun ofRange(start: Int, end: Int): CharSet = CharSet(intArrayOf(start, end), null)

        /** The set of the members a predicate accepts. */
        fun ofPredicate(predicate: (Int) -> Boolean): CharSet = CharSet(IntArray(0), predicate)

        /** The set of every scalar value that is not a line terminator. */
        fun ofAnyButLineTerminator(): CharSet = CharSet(
            intArrayOf(0x0A, 0x0A, 0x0D, 0x0D, 0x2028, 0x2028, 0x2029, 0x2029),
            null,
        ).complement()

        private fun or(left: ((Int) -> Boolean)?, right: ((Int) -> Boolean)?): ((Int) -> Boolean)? = when {
            left == null -> right
            right == null -> left
            else -> { codePoint: Int -> left(codePoint) || right(codePoint) }
        }

        /** The union of two sorted lists of disjoint ranges. */
        private fun merge(left: IntArray, right: IntArray): IntArray {
            if (left.isEmpty()) return right
            if (right.isEmpty()) return left
            val merged = IntArray(left.size + right.size)
            var l = 0
            var r = 0
            var out = 0
            while (l < left.size || r < right.size) {
                val takeLeft = when {
                    r >= right.size -> true
                    l >= left.size -> false
                    else -> left[l] <= right[r]
                }
                if (takeLeft) {
                    merged[out] = left[l]
                    merged[out + 1] = left[l + 1]
                    l += 2
                } else {
                    merged[out] = right[r]
                    merged[out + 1] = right[r + 1]
                    r += 2
                }
                out += 2
            }
            return if (out == merged.size) merged else merged.copyOf(out)
        }

        /** The complement of a sorted list of disjoint ranges. */
        private fun invert(ranges: IntArray): IntArray {
            val result = IntArray(ranges.size + 2)
            var out = 0
            var next = 0
            for (index in ranges.indices step 2) {
                val start = ranges[index]
                val end = ranges[index + 1]
                if (next < start) {
                    result[out] = next
                    result[out + 1] = start - 1
                    out += 2
                }
                next = maxOf(next, end + 1)
            }
            if (next <= MAX) {
                result[out] = next
                result[out + 1] = MAX
                out += 2
            }
            return result.copyOf(out)
        }
    }
}
