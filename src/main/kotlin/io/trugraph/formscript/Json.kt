package io.trugraph.formscript

/** A JSON value, read by [JsonReader]. */
sealed interface Json {
    data class Str(val value: String) : Json

    data class Num(val text: String) : Json

    data class Flag(val value: Boolean) : Json

    data object Null : Json

    data class Arr(val items: List<Json>) : Json

    data class Obj(val entries: Map<String, Json>) : Json

    fun field(key: String): Json = (this as Obj).entries.getValue(key)

    fun fieldOrNull(key: String): Json? = (this as Obj).entries[key]

    fun str(key: String): String = (field(key) as Str).value

    fun strOrNull(key: String): String? = (fieldOrNull(key) as? Str)?.value

    fun int(key: String): Int = (field(key) as Num).text.toInt()

    fun intOrNull(key: String): Int? = (fieldOrNull(key) as? Num)?.text?.toInt()

    fun bool(key: String): Boolean = (field(key) as Flag).value

    fun arr(key: String): List<Json> = (field(key) as Arr).items
}

/**
 * A small JSON reader.
 *
 * The runtime reads its fixtures with this rather than with a library: a second
 * implementation should not share a parser with the first one, and the fixture format
 * is small enough that a dependency would cost more than it saves.
 */
object JsonReader {

    fun parse(text: String): Json {
        val reader = Cursor(text)
        reader.skipWhitespace()
        val value = reader.readValue()
        reader.skipWhitespace()
        if (!reader.atEnd()) throw IllegalArgumentException("trailing content in the JSON document")
        return value
    }

    private class Cursor(private val text: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun readValue(): Json {
            if (atEnd()) throw IllegalArgumentException("the JSON document ends early")
            return when (val c = text[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> Json.Str(readString())
                't' -> readLiteral("true", Json.Flag(true))
                'f' -> readLiteral("false", Json.Flag(false))
                'n' -> readLiteral("null", Json.Null)
                else -> {
                    if (c == '-' || c.isDigit()) readNumber() else throw IllegalArgumentException("unexpected `$c` in the JSON document")
                }
            }
        }

        private fun readLiteral(word: String, value: Json): Json {
            if (!text.startsWith(word, pos)) throw IllegalArgumentException("expected `$word` in the JSON document")
            pos += word.length
            return value
        }

        private fun readObject(): Json {
            pos++
            val entries = LinkedHashMap<String, Json>()
            skipWhitespace()
            if (!atEnd() && text[pos] == '}') {
                pos++
                return Json.Obj(entries)
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                entries[key] = readValue()
                skipWhitespace()
                if (atEnd()) throw IllegalArgumentException("the JSON document ends early")
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return Json.Obj(entries) }
                    else -> throw IllegalArgumentException("expected `,` or `}` in the JSON document")
                }
            }
        }

        private fun readArray(): Json {
            pos++
            val items = mutableListOf<Json>()
            skipWhitespace()
            if (!atEnd() && text[pos] == ']') {
                pos++
                return Json.Arr(items)
            }
            while (true) {
                skipWhitespace()
                items += readValue()
                skipWhitespace()
                if (atEnd()) throw IllegalArgumentException("the JSON document ends early")
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return Json.Arr(items) }
                    else -> throw IllegalArgumentException("expected `,` or `]` in the JSON document")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val value = StringBuilder()
            while (true) {
                if (atEnd()) throw IllegalArgumentException("the JSON document ends early")
                when (val c = text[pos++]) {
                    '"' -> return value.toString()
                    '\\' -> {
                        if (atEnd()) throw IllegalArgumentException("the JSON document ends early")
                        when (val escape = text[pos++]) {
                            '"' -> value.append('"')
                            '\\' -> value.append('\\')
                            '/' -> value.append('/')
                            'b' -> value.append('\b')
                            'f' -> value.append('\u000C')
                            'n' -> value.append('\n')
                            'r' -> value.append('\r')
                            't' -> value.append('\t')
                            'u' -> {
                                val hex = text.substring(pos, pos + 4)
                                pos += 4
                                value.append(hex.toInt(16).toChar())
                            }
                            else -> throw IllegalArgumentException("the escape `\\$escape` is not valid JSON")
                        }
                    }
                    else -> value.append(c)
                }
            }
        }

        private fun readNumber(): Json {
            val start = pos
            if (!atEnd() && text[pos] == '-') pos++
            while (!atEnd() && (text[pos].isDigit() || text[pos] in ".eE+-")) pos++
            return Json.Num(text.substring(start, pos))
        }

        private fun expect(c: Char) {
            if (atEnd() || text[pos] != c) throw IllegalArgumentException("expected `$c` in the JSON document")
            pos++
        }
    }
}
