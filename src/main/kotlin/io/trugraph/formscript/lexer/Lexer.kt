package io.trugraph.formscript.lexer

import io.trugraph.formscript.FormScriptException
import java.math.BigDecimal
import java.math.BigInteger

/**
 * The lexer of FormScript, written from §3 of the specification.
 *
 * The two rules that shape everything else: the minus sign is always its own token
 * (so `a-1` is a subtraction, Spec-3.6), and a literal is recognised by its longest
 * match (so `6mo` is six months and `2026-10-10` is a date).
 */
class Lexer(private val source: String) {

    private var pos = 0
    private var line = 1
    private var column = 1

    fun tokenize(): List<Token> {
        val tokens = mutableListOf<Token>()
        while (true) {
            skipTrivia()
            if (pos >= source.length) {
                tokens += Token(TokenType.EOF, "", line, column, pos, pos)
                return tokens
            }
            tokens += readToken()
        }
    }

    // ---------------------------------------------------------------- trivia

    private fun skipTrivia() {
        while (pos < source.length) {
            val c = source[pos]
            when {
                c == ' ' || c == '\t' || c == '\n' -> advance()
                c == '\r' -> {
                    if (pos + 1 < source.length && source[pos + 1] == '\n') advance() else fail("E-LEX-05", "a lone carriage return")
                }
                c == '#' -> skipLineComment()
                c == '/' && charAt(1) == '/' -> skipLineComment()
                c == '/' && charAt(1) == '*' -> skipBlockComment()
                else -> return
            }
        }
    }

    private fun skipLineComment() {
        while (pos < source.length && source[pos] != '\n') advance()
    }

    private fun skipBlockComment() {
        advance()
        advance()
        while (pos < source.length) {
            if (source[pos] == '*' && charAt(1) == '/') {
                advance()
                advance()
                return
            }
            advance()
        }
        fail("E-LEX-04", "a block comment that is never closed")
    }

    // ---------------------------------------------------------------- tokens

    private fun readToken(): Token {
        val startLine = line
        val startColumn = column
        val startPos = pos
        val c = source[pos]
        return when {
            c == '"' -> readString(startLine, startColumn, startPos)
            c.isDigit() -> readNumber(startLine, startColumn, startPos)
            isNameStart(c) -> readWord(startLine, startColumn, startPos)
            else -> readPunctuation(startLine, startColumn, startPos)
        }
    }

    private fun readWord(startLine: Int, startColumn: Int, startPos: Int): Token {
        if (source[pos] == 'P') {
            val end = tryIsoDuration()
            if (end != null) {
                val text = source.substring(startPos, end)
                repeat(end - startPos) { advance() }
                return Token(TokenType.DURATION, text, startLine, startColumn, startPos, pos, Literal.Span(text))
            }
        }
        while (pos < source.length && isNamePart(source[pos])) advance()
        val text = source.substring(startPos, pos)
        if (text.startsWith("__")) fail("E-SYN-06", "the reserved identifier prefix `__` in `$text`")
        val type = if (text in HARD_KEYWORDS) TokenType.KEYWORD else TokenType.IDENTIFIER
        return Token(type, text, startLine, startColumn, startPos, pos)
    }

    private fun readNumber(startLine: Int, startColumn: Int, startPos: Int): Token {
        val date = tryDate()
        if (date != null) {
            val (end, isDatetime) = date
            val text = source.substring(startPos, end)
            repeat(end - startPos) { advance() }
            val type = if (isDatetime) TokenType.DATETIME else TokenType.DATE
            return Token(type, text, startLine, startColumn, startPos, pos, Literal.Moment(text, isDatetime))
        }

        val digits = StringBuilder()
        while (pos < source.length && (source[pos].isDigit() || source[pos] == '_')) {
            if (source[pos] != '_') digits.append(source[pos])
            advance()
        }

        var fractional = false
        if (pos + 1 < source.length && source[pos] == '.' && source[pos + 1].isDigit()) {
            fractional = true
            digits.append('.')
            advance()
            while (pos < source.length && (source[pos].isDigit() || source[pos] == '_')) {
                if (source[pos] != '_') digits.append(source[pos])
                advance()
            }
        }

        if (pos < source.length && (source[pos] == 'e' || source[pos] == 'E')) {
            val exponent = StringBuilder()
            var look = pos + 1
            if (look < source.length && (source[look] == '+' || source[look] == '-')) {
                exponent.append(source[look])
                look++
            }
            var count = 0
            while (look < source.length && (source[look].isDigit() || source[look] == '_')) {
                if (source[look] != '_') exponent.append(source[look])
                count++
                look++
            }
            if (count > 0) {
                fractional = true
                repeat(look - pos) { advance() }
                digits.append('e').append(exponent)
            }
        }

        if (!fractional) {
            for (unit in SIZE_UNITS) {
                if (source.startsWith(unit, pos) && !isNamePart(charAt(unit.length))) {
                    val text = source.substring(startPos, pos + unit.length)
                    repeat(unit.length) { advance() }
                    return Token(
                        TokenType.SIZE,
                        text,
                        startLine,
                        startColumn,
                        startPos,
                        pos,
                        Literal.Size(BigDecimal(digits.toString()), unit),
                    )
                }
            }
            for (unit in DURATION_UNITS) {
                if (source.startsWith(unit, pos) && !isNamePart(charAt(unit.length))) {
                    val text = source.substring(startPos, pos + unit.length)
                    repeat(unit.length) { advance() }
                    return Token(TokenType.DURATION, text, startLine, startColumn, startPos, pos, Literal.Span(text))
                }
            }
        }

        val text = source.substring(startPos, pos)
        return if (fractional) {
            Token(TokenType.DECIMAL, text, startLine, startColumn, startPos, pos, Literal.Fraction(BigDecimal(digits.toString())))
        } else {
            Token(TokenType.INT, text, startLine, startColumn, startPos, pos, Literal.Whole(BigInteger(digits.toString())))
        }
    }

    private fun readString(startLine: Int, startColumn: Int, startPos: Int): Token {
        advance()
        val value = StringBuilder()
        while (true) {
            if (pos >= source.length) fail("E-LEX-01", "a string literal that is never closed")
            val c = source[pos]
            if (c == '"') {
                advance()
                break
            }
            if (c != '\\') {
                value.append(advance())
                continue
            }
            advance()
            if (pos >= source.length) fail("E-LEX-01", "a string literal that is never closed")
            when (val escape = advance()) {
                '"' -> value.append('"')
                '\\' -> value.append('\\')
                '/' -> value.append('/')
                'n' -> value.append('\n')
                't' -> value.append('\t')
                'r' -> value.append('\r')
                'b' -> value.append('\b')
                'f' -> value.append(FORM_FEED)
                'u' -> {
                    if (charAt(0) != '{') fail("E-LEX-02", "a `\\u` escape without braces")
                    advance()
                    val hex = StringBuilder()
                    while (pos < source.length && source[pos] != '}') {
                        if (hex.length >= 6) fail("E-LEX-02", "a `\\u` escape with more than six hexadecimal digits")
                        if (!isHexDigit(source[pos])) fail("E-LEX-02", "a `\\u` escape with a non-hexadecimal digit")
                        hex.append(advance())
                    }
                    if (pos >= source.length) fail("E-LEX-01", "a string literal that is never closed")
                    advance()
                    if (hex.isEmpty()) fail("E-LEX-02", "a `\\u` escape with no digits")
                    val codePoint = hex.toString().toInt(16)
                    if (codePoint <= 0xFFFF) {
                        value.append(codePoint.toChar())
                    } else {
                        val offset = codePoint - 0x10000
                        value.append((0xD800 + (offset shr 10)).toChar())
                        value.append((0xDC00 + (offset and 0x3FF)).toChar())
                    }
                }
                else -> fail("E-LEX-02", "the escape sequence `\\$escape`")
            }
        }
        val text = source.substring(startPos, pos)
        return Token(TokenType.STRING, text, startLine, startColumn, startPos, pos, Literal.Text(value.toString()))
    }

    private fun readPunctuation(startLine: Int, startColumn: Int, startPos: Int): Token {
        fun punct(text: String, type: TokenType): Token {
            repeat(text.length) { advance() }
            return Token(type, text, startLine, startColumn, startPos, pos)
        }
        val two = if (pos + 1 < source.length) source.substring(pos, pos + 2) else ""
        when (two) {
            "->>" -> return punct("->>", TokenType.FAT_ARROW)
            "->" -> return punct("->", TokenType.ARROW)
            ".." -> return punct("..", TokenType.DOTDOT)
            "==" -> return punct("==", TokenType.EQ)
            "!=" -> return punct("!=", TokenType.NE)
            "<=" -> return punct("<=", TokenType.LE)
            ">=" -> return punct(">=", TokenType.GE)
            "??" -> return punct("??", TokenType.COALESCE)
            else -> Unit
        }
        val c = source[pos]
        val type = when (c) {
            '{' -> TokenType.LBRACE
            '}' -> TokenType.RBRACE
            '(' -> TokenType.LPAREN
            ')' -> TokenType.RPAREN
            '[' -> TokenType.LBRACKET
            ']' -> TokenType.RBRACKET
            ':' -> TokenType.COLON
            ',' -> TokenType.COMMA
            ';' -> TokenType.SEMICOLON
            '=' -> TokenType.EQUALS
            '.' -> TokenType.DOT
            '?' -> TokenType.QUESTION
            '$' -> TokenType.DOLLAR
            '!' -> TokenType.BANG
            '+' -> TokenType.PLUS
            '-' -> TokenType.MINUS
            '*' -> TokenType.STAR
            '/' -> TokenType.SLASH
            '%' -> TokenType.PERCENT
            '<' -> TokenType.LT
            '>' -> TokenType.GT
            else -> fail("E-LEX-03", "the character `$c`")
        }
        return punct(c.toString(), type)
    }

    // ---------------------------------------------------------------- shapes

    /** Matches a date or datetime literal; returns its end offset and whether it carries a time. */
    private fun tryDate(): Pair<Int, Boolean>? {
        var i = pos

        fun digits(from: Int, count: Int): Int {
            var seen = 0
            while (seen < count && from + seen < source.length && source[from + seen].isDigit()) seen++
            return seen
        }

        if (digits(i, 4) != 4) return null
        i += 4
        if (i >= source.length || source[i] != '-') return null
        i++
        if (digits(i, 2) != 2) return null
        i += 2
        if (i >= source.length || source[i] != '-') return null
        i++
        if (digits(i, 2) != 2) return null
        i += 2

        if (i >= source.length || source[i] != 'T') return i to false
        i++
        if (digits(i, 2) != 2) return null
        i += 2
        if (i >= source.length || source[i] != ':') return null
        i++
        if (digits(i, 2) != 2) return null
        i += 2
        if (i >= source.length || source[i] != ':') return null
        i++
        if (digits(i, 2) != 2) return null
        i += 2

        if (i < source.length && source[i] == 'Z') {
            i++
        } else if (i < source.length && (source[i] == '+' || source[i] == '-')) {
            i++
            if (digits(i, 2) != 2) return null
            i += 2
            if (i >= source.length || source[i] != ':') return null
            i++
            if (digits(i, 2) != 2) return null
            i += 2
        }
        return i to true
    }

    /** Matches an ISO 8601 duration such as `P1Y2M3D` or `PT30M`; returns its end offset. */
    private fun tryIsoDuration(): Int? {
        var i = pos + 1
        var dateParts = 0
        for (unit in listOf('Y', 'M', 'W', 'D')) {
            val mark = i
            while (i < source.length && source[i].isDigit()) i++
            if (i > mark && i < source.length && source[i] == unit) {
                i++
                dateParts++
            } else {
                i = mark
            }
        }
        var timeParts = 0
        if (i < source.length && source[i] == 'T') {
            val start = i
            i++
            for (unit in listOf('H', 'M', 'S')) {
                val mark = i
                while (i < source.length && source[i].isDigit()) i++
                if (i > mark && i < source.length && source[i] == unit) {
                    i++
                    timeParts++
                } else {
                    i = mark
                }
            }
            if (timeParts == 0) i = start
        }
        if (dateParts == 0 && timeParts == 0) return null
        if (isNamePart(charAt(i - pos))) return null
        return i
    }

    // ---------------------------------------------------------------- helpers

    private fun advance(): Char {
        val c = source[pos++]
        if (c == '\n') {
            line++
            column = 1
        } else {
            column++
        }
        return c
    }

    private fun charAt(offset: Int): Char? {
        val at = pos + offset
        return if (at < source.length) source[at] else null
    }

    private fun isHexDigit(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun isNameStart(c: Char): Boolean = c == '_' || c in 'a'..'z' || c in 'A'..'Z'

    private fun isNamePart(c: Char?): Boolean = c != null && (isNameStart(c) || c in '0'..'9')

    private fun fail(code: String, detail: String): Nothing =
        throw FormScriptException(code, detail, line, column)

    private companion object {
        /** §20: the words that are never identifiers. */
        val HARD_KEYWORDS = setOf(
            "and", "any", "as", "between", "else", "false", "if", "in", "inapplicable",
            "is", "match", "not", "null", "of", "or", "self", "this", "true", "warn",
        )

        /** §4.4: the units of a size bound, longest first. */
        val SIZE_UNITS = listOf("KB", "MB", "GB", "B")

        /** §3.6: the units of a short duration, longest first (`mo` before `m`, Spec-3.13). */
        val DURATION_UNITS = listOf("mo", "s", "m", "h", "d", "w", "y")

        const val FORM_FEED = '\u000C'
    }
}
