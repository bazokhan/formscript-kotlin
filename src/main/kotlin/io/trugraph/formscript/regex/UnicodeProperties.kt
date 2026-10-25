package io.trugraph.formscript.regex

import java.lang.Character.UnicodeScript

/**
 * The Unicode property classes of Spec-6.40: `\p{…}` for the General_Category and the
 * Script properties.
 *
 * The tables are the ones of the platform, so their Unicode version is the version the
 * JDK carries (15.0 on JDK 21) and not the 16.0 the profile pins (Spec-5.39).
 */
internal object UnicodeProperties {

    /** The General_Category classes, by their two-letter code. */
    private val CATEGORIES: Map<String, Set<Int>> = mapOf(
        "C" to setOf(
            Character.UNASSIGNED.toInt(),
            Character.CONTROL.toInt(),
            Character.FORMAT.toInt(),
            Character.PRIVATE_USE.toInt(),
            Character.SURROGATE.toInt(),
        ),
        "Cc" to setOf(Character.CONTROL.toInt()),
        "Cf" to setOf(Character.FORMAT.toInt()),
        "Cn" to setOf(Character.UNASSIGNED.toInt()),
        "Co" to setOf(Character.PRIVATE_USE.toInt()),
        "Cs" to setOf(Character.SURROGATE.toInt()),
        "L" to setOf(
            Character.UPPERCASE_LETTER.toInt(),
            Character.LOWERCASE_LETTER.toInt(),
            Character.TITLECASE_LETTER.toInt(),
            Character.MODIFIER_LETTER.toInt(),
            Character.OTHER_LETTER.toInt(),
        ),
        "Ll" to setOf(Character.LOWERCASE_LETTER.toInt()),
        "Lm" to setOf(Character.MODIFIER_LETTER.toInt()),
        "Lo" to setOf(Character.OTHER_LETTER.toInt()),
        "Lt" to setOf(Character.TITLECASE_LETTER.toInt()),
        "Lu" to setOf(Character.UPPERCASE_LETTER.toInt()),
        "M" to setOf(Character.NON_SPACING_MARK.toInt()),
        "Mc" to emptySet(),
        "Me" to emptySet(),
        "Mn" to setOf(Character.NON_SPACING_MARK.toInt()),
        "N" to setOf(
            Character.DECIMAL_DIGIT_NUMBER.toInt(),
            Character.LETTER_NUMBER.toInt(),
            Character.OTHER_NUMBER.toInt(),
        ),
        "Nd" to setOf(Character.DECIMAL_DIGIT_NUMBER.toInt()),
        "Nl" to setOf(Character.LETTER_NUMBER.toInt()),
        "No" to setOf(Character.OTHER_NUMBER.toInt()),
        "P" to setOf(
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        ),
        "Pc" to setOf(Character.CONNECTOR_PUNCTUATION.toInt()),
        "Pd" to setOf(Character.DASH_PUNCTUATION.toInt()),
        "Pe" to setOf(Character.END_PUNCTUATION.toInt()),
        "Pf" to setOf(Character.FINAL_QUOTE_PUNCTUATION.toInt()),
        "Pi" to setOf(Character.INITIAL_QUOTE_PUNCTUATION.toInt()),
        "Po" to setOf(Character.OTHER_PUNCTUATION.toInt()),
        "Ps" to setOf(Character.START_PUNCTUATION.toInt()),
        "S" to setOf(
            Character.MATH_SYMBOL.toInt(),
            Character.CURRENCY_SYMBOL.toInt(),
            Character.MODIFIER_SYMBOL.toInt(),
            Character.OTHER_SYMBOL.toInt(),
        ),
        "Sc" to setOf(Character.CURRENCY_SYMBOL.toInt()),
        "Sk" to setOf(Character.MODIFIER_SYMBOL.toInt()),
        "Sm" to setOf(Character.MATH_SYMBOL.toInt()),
        "So" to setOf(Character.OTHER_SYMBOL.toInt()),
        "Z" to setOf(
            Character.SPACE_SEPARATOR.toInt(),
            Character.LINE_SEPARATOR.toInt(),
            Character.PARAGRAPH_SEPARATOR.toInt(),
        ),
        "Zl" to setOf(Character.LINE_SEPARATOR.toInt()),
        "Zp" to setOf(Character.PARAGRAPH_SEPARATOR.toInt()),
        "Zs" to setOf(Character.SPACE_SEPARATOR.toInt()),
    )

    /** The long General_Category names, as the property escapes spell them. */
    private val LONG_NAMES: Map<String, String> = mapOf(
        "Other" to "C",
        "Control" to "Cc",
        "Format" to "Cf",
        "Unassigned" to "Cn",
        "Private_Use" to "Co",
        "Surrogate" to "Cs",
        "Letter" to "L",
        "Uppercase_Letter" to "Lu",
        "Lowercase_Letter" to "Ll",
        "Titlecase_Letter" to "Lt",
        "Modifier_Letter" to "Lm",
        "Other_Letter" to "Lo",
        "Mark" to "M",
        "Nonspacing_Mark" to "Mn",
        "Spacing_Mark" to "Mc",
        "Enclosing_Mark" to "Me",
        "Number" to "N",
        "Decimal_Number" to "Nd",
        "Letter_Number" to "Nl",
        "Other_Number" to "No",
        "Punctuation" to "P",
        "Connector_Punctuation" to "Pc",
        "Dash_Punctuation" to "Pd",
        "Open_Punctuation" to "Ps",
        "Close_Punctuation" to "Pe",
        "Initial_Punctuation" to "Pi",
        "Final_Punctuation" to "Pf",
        "Other_Punctuation" to "Po",
        "Symbol" to "S",
        "Math_Symbol" to "Sm",
        "Currency_Symbol" to "Sc",
        "Modifier_Symbol" to "Sk",
        "Other_Symbol" to "So",
        "Separator" to "Z",
        "Space_Separator" to "Zs",
        "Line_Separator" to "Zl",
        "Paragraph_Separator" to "Zp",
    )

    /** The set a property name names, or null when the name is not a property. */
    fun set(name: String): CharSet? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null

        val category = CATEGORIES[trimmed] ?: CATEGORIES[LONG_NAMES[trimmed] ?: ""] ?: return scriptSet(trimmed)
        val types = category
        return CharSet.ofPredicate { codePoint -> Character.getType(codePoint) in types }
    }

    /** The set a Script name names. */
    private fun scriptSet(name: String): CharSet? {
        val script = scriptOf(name) ?: return null
        return CharSet.ofPredicate { codePoint -> UnicodeScript.of(codePoint) == script }
    }

    /** The script a name names, in the spellings the property escapes use. */
    private fun scriptOf(name: String): UnicodeScript? {
        var text = name.trim()
        if (text.startsWith("Script_Extensions=")) return null
        if (text.startsWith("Script=")) text = text.removePrefix("Script=")
        if (text.startsWith("sc=")) text = text.removePrefix("sc=")
        if (text.startsWith("Is")) text = text.removePrefix("Is")
        val key = text.replace('_', ' ').replace(" ", "").uppercase()
        return try {
            UnicodeScript.forName(key)
        } catch (error: IllegalArgumentException) {
            null
        }
    }
}
