package io.trugraph.formscript.analysis

import io.trugraph.formscript.regex.PatternException
import io.trugraph.formscript.regex.RegexProgram
import java.text.Normalizer

/**
 * The regular-expression dialect of Spec-6.40, and the engine behind it.
 *
 * The engine is a Thompson NFA: the matcher steps every state that is alive at a
 * position at once, so the work is the length of the subject times the size of the
 * program. There is no backtracking, and no pattern can make the matcher take longer
 * than that — which is what Spec-6.39 asks for.
 *
 * The dialect is RE2's syntax restricted to literals, `.`, character classes, the ASCII
 * Perl classes, `\p{…}`, the anchors, alternation, groups, and the quantifiers with
 * their lazy forms. Backreferences, lookaround, and word boundaries are not in it, and
 * a pattern outside the dialect does not compile (E-BOUND-04).
 */
object PatternDialect {

    /** What the dialect says about a pattern. */
    data class Verdict(val ok: Boolean, val reason: String? = null)

    /** Checks a pattern against the dialect of Spec-6.40. */
    fun check(pattern: String): Verdict = try {
        compile(pattern)
        Verdict(true)
    } catch (error: PatternException) {
        Verdict(false, error.message)
    }

    /** Compiles a pattern of the dialect; throws when the engine cannot compile it. */
    fun compile(pattern: String): RegexProgram = RegexProgram.compile(pattern)

    /** The NFC form of a text (Spec-5.34). */
    fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)

    /**
     * Whether the pattern matches anywhere in the subject (Spec-6.40).
     *
     * The subject is the NFC form of the text (Spec-5.34), and a pattern that does
     * not compile matches nothing.
     */
    fun matches(subject: String, pattern: String): Boolean = try {
        compile(pattern).matches(normalize(subject))
    } catch (error: PatternException) {
        false
    }
}
