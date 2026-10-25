package io.trugraph.formscript.analysis

import java.text.Normalizer
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * The regular-expression dialect of Spec-6.40: the syntax of RE2 — linear-time, no
 * backreferences, no lookaround — restricted to literals, `.`, character classes, the
 * ASCII Perl classes, `\p{…}`, anchors, alternation, groups and the quantifiers with
 * their lazy forms.
 *
 * The engine underneath is Java's `java.util.regex`, which backtracks. The dialect is
 * checked here, so this runtime accepts the patterns the specification admits; the
 * linear-time guarantee of Spec-6.39 is not yet met by the engine.
 */
object PatternDialect {

    private val BACKREFERENCE = Regex("\\\\[1-9]")

    private val LOOKAROUND = Regex("\\(\\?(?:=|!|<=|<!)")

    private val UNICODE_ESCAPE = Regex("\\\\u\\{([0-9A-Fa-f]{1,6})}")

    private val PROPERTY = Regex("\\\\p\\{([^}]*)}")

    /** What the dialect says about a pattern. */
    data class Verdict(val ok: Boolean, val reason: String? = null)

    /** Checks a pattern against the dialect of Spec-6.40. */
    fun check(pattern: String): Verdict {
        if (BACKREFERENCE.containsMatchIn(pattern)) {
            return Verdict(false, "backreferences are not in the RE2 dialect")
        }
        if (LOOKAROUND.containsMatchIn(pattern)) {
            return Verdict(false, "lookaround is not in the RE2 dialect")
        }
        return try {
            compile(pattern)
            Verdict(true)
        } catch (error: PatternSyntaxException) {
            Verdict(false, error.description ?: "the pattern does not compile")
        }
    }

    /** Compiles a pattern of the dialect; throws when the engine cannot compile it. */
    fun compile(pattern: String): Pattern = Pattern.compile(translate(pattern))

    /**
     * Whether the pattern matches anywhere in the subject (Spec-6.40).
     *
     * The subject is the NFC form of the text (Spec-5.34), and a pattern that does
     * not compile matches nothing.
     */
    fun matches(subject: String, pattern: String): Boolean = try {
        compile(pattern).matcher(java.text.Normalizer.normalize(subject, java.text.Normalizer.Form.NFC)).find()
    } catch (error: PatternSyntaxException) {
        false
    }

    /**
     * Rewrites the two spellings the dialect and Java disagree on: `\u{…}` becomes
     * `\x{…}`, and a Unicode property that names a script rather than a category
     * becomes the `Is…` form Java knows.
     */
    private fun translate(pattern: String): String {
        val unicode = UNICODE_ESCAPE.replace(pattern) { match ->
            "\\x{${match.groupValues[1]}}"
        }
        return PROPERTY.replace(unicode) { match ->
            val name = match.groupValues[1]
            if (name.length <= 2) match.value else "\\p{Is$name}"
        }
    }
}
