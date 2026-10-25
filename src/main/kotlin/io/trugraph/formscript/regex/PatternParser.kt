package io.trugraph.formscript.regex

/** A node of a parsed pattern. */
internal sealed interface RegexNode {

    /** A run of literal scalar values. */
    data class Literal(val codePoints: IntArray) : RegexNode

    /** One scalar value out of a set. */
    data class CharMatch(val set: CharSet) : RegexNode

    /** `^`: the start of the subject. */
    data object StartAnchor : RegexNode

    /** `$`: the end of the subject. */
    data object EndAnchor : RegexNode

    /** `\b` and `\B`: a word boundary, or the absence of one. */
    data class WordBoundary(val negated: Boolean) : RegexNode

    /** Nothing at all. */
    data object Empty : RegexNode

    /** A sequence of nodes, matched one after the other. */
    data class Sequence(val parts: List<RegexNode>) : RegexNode

    /** Alternatives, one of which is matched. */
    data class Alternation(val options: List<RegexNode>) : RegexNode

    /** A repeated node; `max` is null when the repetition is unbounded. */
    data class Repeat(
        val node: RegexNode,
        val min: Int,
        val max: Int?,
        val greedy: Boolean,
    ) : RegexNode
}

/** The pattern is not one the dialect admits. */
class PatternException(message: String) : Exception(message)

/**
 * The parser of the RE2 dialect of Spec-6.40.
 *
 * The dialect is RE2's syntax restricted to literals, `.`, character classes, the ASCII
 * Perl classes, `\p{…}`, the anchors, alternation, groups, and the quantifiers with
 * their lazy forms. Backreferences, lookaround, and word boundaries are not in it.
 */
internal class PatternParser(private val input: IntArray) {

    private var position = 0

    /** Parses the whole pattern. */
    fun parse(): RegexNode {
        val node = parseAlternation()
        if (position < input.size) throw PatternException("unmatched )")
        return node
    }

    private fun parseAlternation(): RegexNode {
        val options = mutableListOf(parseSequence())
        while (peek() == '|'.code) {
            position++
            options += parseSequence()
        }
        return if (options.size == 1) options[0] else RegexNode.Alternation(options)
    }

    private fun parseSequence(): RegexNode {
        val parts = mutableListOf<RegexNode>()
        while (true) {
            val codePoint = peek() ?: break
            if (codePoint == '|'.code || codePoint == ')'.code) break
            val atom = parseAtom()
            val quantified = parseQuantifier(atom)
            parts += quantified ?: atom
        }
        return when (parts.size) {
            0 -> RegexNode.Empty
            1 -> parts[0]
            else -> RegexNode.Sequence(parts)
        }
    }

    /** The quantifier of an atom, or null when there is none. */
    private fun parseQuantifier(atom: RegexNode): RegexNode? {
        val codePoint = peek() ?: return null
        return when (codePoint) {
            '*'.code -> { position++; quantifier(atom, 0, null) }
            '+'.code -> { position++; quantifier(atom, 1, null) }
            '?'.code -> { position++; quantifier(atom, 0, 1) }
            '{'.code -> parseBoundedQuantifier(atom)
            else -> null
        }
    }

    private fun quantifier(node: RegexNode, min: Int, max: Int?): RegexNode {
        val greedy = if (peek() == '?'.code) {
            position++
            false
        } else {
            true
        }
        return RegexNode.Repeat(node, min, max, greedy)
    }

    /** A `{m,n}` quantifier, or null when the braces are not one. */
    private fun parseBoundedQuantifier(atom: RegexNode): RegexNode? {
        val mark = position
        position++
        val min = readDigits() ?: return null
        var max: Int? = min
        if (peek() == ','.code) {
            position++
            max = if (peek() == '}'.code) null else readDigits() ?: return null
        }
        if (peek() != '}'.code) return null
        position++
        if (max != null && max < min) throw PatternException("invalid repeat count")
        if (min > MAX_REPEAT || (max ?: 0) > MAX_REPEAT) {
            throw PatternException("the repeat count is too large")
        }
        return quantifier(atom, min, max)
    }

    private fun readDigits(): Int? {
        var digits = ""
        while (true) {
            val codePoint = peek() ?: break
            if (codePoint < '0'.code || codePoint > '9'.code) break
            digits += codePoint.toChar()
            position++
        }
        if (digits.isEmpty()) return null
        return digits.toIntOrNull()
    }

    private fun parseAtom(): RegexNode {
        val codePoint = next()
        return when (codePoint) {
            '('.code -> parseGroup()
            '['.code -> parseClass()
            '.'.code -> RegexNode.CharMatch(CharSet.ofAnyButLineTerminator())
            '^'.code -> RegexNode.StartAnchor
            '$'.code -> RegexNode.EndAnchor
            '\\'.code -> parseEscape(false)
            else -> RegexNode.Literal(intArrayOf(codePoint))
        }
    }

    private fun parseGroup(): RegexNode {
        if (peek() == '?'.code) {
            position++
            val codePoint = peek() ?: throw PatternException("unterminated group")
            if (codePoint != ':'.code) {
                throw PatternException("lookaround and named groups are not in the RE2 dialect")
            }
            position++
        }
        val node = parseAlternation()
        if (peek() != ')'.code) throw PatternException("missing closing )")
        position++
        return node
    }

    private fun parseClass(): RegexNode {
        var negated = false
        if (peek() == '^'.code) {
            negated = true
            position++
        }
        var set = CharSet.EMPTY
        var first = true
        while (true) {
            val codePoint = peek() ?: throw PatternException("missing closing ]")
            if (codePoint == ']'.code && !first) {
                position++
                break
            }
            first = false
            position++
            val item = if (codePoint == '\\'.code) parseEscape(true) else RegexNode.Literal(intArrayOf(codePoint))
            val after = peek()
            if (after == '-'.code && position + 1 < input.size && input[position + 1] != ']'.code) {
                position++
                val endCode = next()
                val endItem = if (endCode == '\\'.code) parseEscape(true) else RegexNode.Literal(intArrayOf(endCode))
                val start = singleCodePoint(item) ?: throw PatternException("invalid character range")
                val end = singleCodePoint(endItem) ?: throw PatternException("invalid character range")
                if (start > end) throw PatternException("invalid character range")
                set = set.union(CharSet.ofRange(start, end))
            } else {
                set = set.union(charSetOf(item))
            }
        }
        return RegexNode.CharMatch(if (negated) set.complement() else set)
    }

    /** The single scalar value a class item names, or null when it names a set. */
    private fun singleCodePoint(node: RegexNode): Int? = when (node) {
        is RegexNode.Literal -> if (node.codePoints.size == 1) node.codePoints[0] else null
        else -> null
    }

    private fun charSetOf(node: RegexNode): CharSet = when (node) {
        is RegexNode.CharMatch -> node.set
        is RegexNode.Literal -> CharSet.of(node.codePoints[0])
        else -> CharSet.EMPTY
    }

    private fun parseEscape(inClass: Boolean): RegexNode {
        val codePoint = next()
        return when (codePoint) {
            'd'.code -> RegexNode.CharMatch(CharSet.ofRange('0'.code, '9'.code))
            'D'.code -> RegexNode.CharMatch(CharSet.ofRange('0'.code, '9'.code).complement())
            'w'.code -> RegexNode.CharMatch(WORD)
            'W'.code -> RegexNode.CharMatch(WORD.complement())
            's'.code -> RegexNode.CharMatch(SPACE)
            'S'.code -> RegexNode.CharMatch(SPACE.complement())
            'p'.code -> RegexNode.CharMatch(property(false))
            'P'.code -> RegexNode.CharMatch(property(true))
            'n'.code -> literal(0x0A)
            'r'.code -> literal(0x0D)
            't'.code -> literal(0x09)
            'f'.code -> literal(0x0C)
            'v'.code -> literal(0x0B)
            'a'.code -> literal(0x07)
            '0'.code -> literal(0x00)
            'b'.code -> if (inClass) literal(0x08) else RegexNode.WordBoundary(false)
            'B'.code -> if (inClass) {
                throw PatternException("invalid escape sequence")
            } else {
                RegexNode.WordBoundary(true)
            }
            'x'.code -> literal(readHex(2))
            'u'.code -> literal(readUnicode())
            else -> when {
                codePoint in '1'.code..'9'.code ->
                    throw PatternException("backreferences are not in the RE2 dialect")
                isEscapablePunctuation(codePoint) -> literal(codePoint)
                else -> throw PatternException("invalid escape sequence")
            }
        }
    }

    private fun property(negated: Boolean): CharSet {
        if (peek() != '{'.code) throw PatternException("a property name must be in braces")
        position++
        val name = StringBuilder()
        while (true) {
            val codePoint = peek() ?: throw PatternException("unterminated property name")
            position++
            if (codePoint == '}'.code) break
            name.appendCodePoint(codePoint)
        }
        val set = UnicodeProperties.set(name.toString())
            ?: throw PatternException("unknown Unicode property '${name}'")
        return if (negated) set.complement() else set
    }

    /** The scalar value of a `\xHH` escape. */
    private fun readHex(length: Int): Int {
        var digits = ""
        while (digits.length < length) {
            val codePoint = peek() ?: break
            if (!isHexDigit(codePoint)) break
            digits += codePoint.toChar()
            position++
        }
        if (digits.isEmpty()) throw PatternException("invalid hexadecimal escape")
        return digits.toInt(16)
    }

    /** The scalar value of a `\uHHHH` or `\u{…}` escape. */
    private fun readUnicode(): Int {
        if (peek() == '{'.code) {
            position++
            var digits = ""
            while (true) {
                val codePoint = peek() ?: throw PatternException("unterminated escape")
                position++
                if (codePoint == '}'.code) break
                if (!isHexDigit(codePoint)) throw PatternException("invalid Unicode escape")
                digits += codePoint.toChar()
            }
            if (digits.isEmpty() || digits.length > 6) throw PatternException("invalid Unicode escape")
            val value = digits.toInt(16)
            if (value > CharSet.MAX) throw PatternException("invalid Unicode escape")
            return value
        }
        return readHex(4)
    }

    private fun literal(codePoint: Int): RegexNode = RegexNode.Literal(intArrayOf(codePoint))

    private fun peek(): Int? = if (position < input.size) input[position] else null

    private fun next(): Int {
        if (position >= input.size) throw PatternException("the pattern ends early")
        return input[position++]
    }

    private fun isHexDigit(codePoint: Int): Boolean =
        (codePoint >= '0'.code && codePoint <= '9'.code) ||
            (codePoint >= 'a'.code && codePoint <= 'f'.code) ||
            (codePoint >= 'A'.code && codePoint <= 'F'.code)

    /** The punctuation a backslash may escape. */
    private fun isEscapablePunctuation(codePoint: Int): Boolean = when (codePoint) {
        '^'.code, '$'.code, '\\'.code, '.'.code, '*'.code, '+'.code, '?'.code,
        '('.code, ')'.code, '['.code, ']'.code, '{'.code, '}'.code, '|'.code,
        '/'.code, '-'.code,
        -> true
        else -> false
    }

    private companion object {

        /** The largest repetition the engine expands. */
        const val MAX_REPEAT = 1000

        /** The ASCII word characters of `\w`. */
        val WORD: CharSet = CharSet.ofRange('0'.code, '9'.code)
            .union(CharSet.ofRange('A'.code, 'Z'.code))
            .union(CharSet.ofRange('a'.code, 'z'.code))
            .union(CharSet.of('_'.code))

        /** The ASCII whitespace characters of `\s`. */
        val SPACE: CharSet = CharSet.of(0x20)
            .union(CharSet.of(0x09))
            .union(CharSet.of(0x0A))
            .union(CharSet.of(0x0B))
            .union(CharSet.of(0x0C))
            .union(CharSet.of(0x0D))
    }
}
