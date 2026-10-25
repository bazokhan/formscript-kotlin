package io.trugraph.formscript

import io.trugraph.formscript.analysis.PatternDialect
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration

/**
 * The regular-expression engine of Spec-6.39 and Spec-6.40.
 *
 * The answers are the ones the first implementation gives, so that the two engines are
 * judged against the same table.
 */
class RegexTest {

    private fun matches(subject: String, pattern: String): Boolean =
        PatternDialect.matches(subject, pattern)

    @Test
    fun `matches the way the first implementation matches`() {
        val cases = listOf(
            Triple("abc", "xxabcxx", true),
            Triple("^abc$", "abc", true),
            Triple("^abc$", "abcd", false),
            Triple("a*", "aaa", true),
            Triple("a*", "b", true),
            Triple("a+", "b", false),
            Triple("(a|b)+", "abab", true),
            Triple("(ab)+", "abab", true),
            Triple("[a-z]+", "abc123", true),
            Triple("[a-z]+", "ABC", false),
            Triple("[^a-z]+", "ABC", true),
            Triple("\\d{3}", "abc123", true),
            Triple("\\d{3}", "12", false),
            Triple("\\d{3}-\\d{4}", "555-1234", true),
            Triple("^(\\+\\d{1,2}\\s?)?\\(?\\d{3}\\)?[\\s.-]?\\d{3}[\\s.-]?\\d{4}$", "+1 (555) 123-4567", true),
            Triple("^(\\+\\d{1,2}\\s?)?\\(?\\d{3}\\)?[\\s.-]?\\d{3}[\\s.-]?\\d{4}$", "5551234567", true),
            Triple("^(\\+\\d{1,2}\\s?)?\\(?\\d{3}\\)?[\\s.-]?\\d{3}[\\s.-]?\\d{4}$", "nope", false),
            Triple("^[0]{1}[0-9]{9}$", "0123456789", true),
            Triple("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,4}", "a.b@example.co", true),
            Triple("", "anything", true),
            Triple("^$", "", true),
            Triple("^$", "x", false),
            Triple(".", "x", true),
            Triple(".", "\n", false),
            Triple("a.c", "a\nc", false),
            Triple("a.c", "abc", true),
            Triple("\\s", " ", true),
            Triple("\\S", " ", false),
            Triple("\\w+", "hello_1", true),
            Triple("\\W", "a", false),
            Triple("x*?y", "xxxy", true),
            Triple("a{2,3}", "aa", true),
            Triple("a{2,3}", "a", false),
            Triple("a{2,}", "aaaa", true),
            Triple("a{0}", "b", true),
            Triple("(a|b)*c", "ababc", true),
            Triple("^\\w+@\\w+\\.[a-z]{2,}$", "user@site.io", true),
            Triple("\\u{1F600}", "\uD83D\uDE00", true),
            Triple("\\x41", "A", true),
            Triple("\\n", "\n", true),
            Triple("\\t", "\t", true),
            Triple("a\\/b", "a/b", true),
            Triple("[.]", ".", true),
            Triple("[-a]", "-", true),
            Triple("[a-]", "-", true),
            Triple("(?:ab)+", "abab", true),
            Triple("a(b|c)d", "acd", true),
            Triple("^$", "\n", false),
            Triple("$", "", true),
            Triple("^", "", true),
            Triple("b", "abc", true),
            Triple("[0-9]{4}-[0-9]{2}-[0-9]{2}", "2026-10-24", true),
            Triple("\\p{L}+", "abc", true),
            Triple("\\p{Nd}+", "123", true),
            Triple("\\p{Script=Greek}+", "αβγ", true),
            Triple("\\P{L}", "1", true),
            Triple("(a*)*b", "aaab", true),
            Triple("(a+)+b", "aaaaaaaaaaaaaaaaX", false),
            Triple("\\bword\\b", "a word here", true),
            Triple("[[]", "[", true),
            Triple("a|", "a", true),
            Triple("(|a)b", "b", true),
            Triple("^a$", "a\n", false),
            Triple("x$", "x\n", false),
        )

        for ((pattern, subject, expected) in cases) {
            val actual = matches(subject, pattern)
            assertTrue(
                actual == expected,
                "the pattern '$pattern' against '$subject' should ${if (expected) "match" else "not match"}",
            )
        }
    }

    @Test
    fun `a pattern outside the dialect does not compile`() {
        for (pattern in listOf("[a", "a{2,1}", "a\\q", "(?=a)", "a\\1")) {
            val verdict = PatternDialect.check(pattern)
            assertFalse(verdict.ok, "the pattern '$pattern' is not in the dialect")
        }
    }

    @Test
    fun `a pattern that does not compile matches nothing`() {
        assertFalse(matches("anything", "[a"))
        assertFalse(matches("anything", "a\\1"))
    }

    @Test
    fun `the matching is linear in the length of the subject`() {
        assertTimeoutPreemptively(Duration.ofSeconds(20)) {
            val subject = "a".repeat(20000)
            assertFalse(matches(subject + "X", "(a+)+b"))
            assertTrue(matches(subject + "b", "(a+)+b"))
        }
    }
}
