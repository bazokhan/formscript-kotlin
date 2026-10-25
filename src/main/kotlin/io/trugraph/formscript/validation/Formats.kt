package io.trugraph.formscript.validation

/**
 * The `email`, `phone` and `url` grammars of §4.8.
 *
 * The specification fixes none of them, so these are this implementation's choice.
 */
object Formats {

    private val EMAIL = Regex("^[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*$")

    private val PHONE = Regex("^\\+?[0-9](?:[0-9 ()-]*[0-9])?$")

    private val URL = Regex("^[A-Za-z][A-Za-z0-9+.-]*:(?://)?[^\\s]+$")

    /** Whether the text matches the grammar of the format. */
    fun matches(name: String, text: String): Boolean = when (name) {
        "email" -> EMAIL.matches(text)
        "phone" -> PHONE.matches(text)
        "url" -> URL.matches(text)
        else -> false
    }

    /** Whether a string has between 7 and 15 digits, the E.164 count. */
    fun hasE164DigitCount(text: String): Boolean {
        val digits = text.filter { it.isDigit() }
        return digits.length in 7..15
    }
}
