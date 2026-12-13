package io.trugraph.formscript.engine

/**
 * A compact JSON writer, matching the first implementation's serialisation.
 *
 * The journal hashes the JSON of an entry and of the state document, so a writer
 * that differs by one space, one key order or one escaped character produces a
 * different history for the same transactions. That is why this is written out
 * rather than taken from a library: the form of the text is part of the contract
 * (Spec-9.16), not an implementation detail.
 *
 * The value model is deliberately small: `Map<String, Any?>` for an object, in
 * the order the map iterates, `List<Any?>` for an array, and the scalars JSON
 * has. [Omitted] marks a member that is not written at all, which is what a key
 * whose value is absent does in the first implementation.
 */
object JsonWriter {
    /** A member that is not written: the key is absent, not `null`. */
    object Omitted

    fun write(value: Any?): String {
        val out = StringBuilder()
        append(out, value)
        return out.toString()
    }

    private fun append(out: StringBuilder, value: Any?) {
        when (value) {
            Omitted -> Unit
            null -> out.append("null")
            is String -> appendString(out, value)
            is Boolean -> out.append(if (value) "true" else "false")
            is Int -> out.append(value.toString())
            is Long -> out.append(value.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((key, item) in value) {
                    if (item === Omitted) continue
                    if (!first) out.append(',')
                    first = false
                    appendString(out, key as String)
                    out.append(':')
                    append(out, item)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                for ((position, item) in value.withIndex()) {
                    if (position > 0) out.append(',')
                    append(out, item)
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("the journal writer has no form for ${value::class}")
        }
    }

    /**
     * A JSON string, escaped as the first implementation escapes one: the two
     * mandatory escapes, the short forms for the control characters that have
     * them, and `\u00xx` for the rest. Everything else is written as it is,
     * because the text is UTF-8 and JSON does not require escaping it.
     */
    private fun appendString(out: StringBuilder, text: String) {
        out.append('"')
        for (character in text) {
            when (character) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else ->
                    if (character < ' ') {
                        out.append("\\u")
                        out.append(character.code.toString(16).padStart(4, '0'))
                    } else {
                        out.append(character)
                    }
            }
        }
        out.append('"')
    }
}
