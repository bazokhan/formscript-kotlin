package io.trugraph.formscript

import io.trugraph.formscript.analysis.PatternDialect
import io.trugraph.formscript.analysis.RejectHarness
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The bound checks of Spec-10.22 and the pattern check of Spec-6.40.
 */
class BoundsTest {

    private fun code(document: String): String? = RejectHarness.firstError(document)

    @Test
    fun `a min above a max is E-BOUND-01`() {
        assertEquals(
            "E-BOUND-01",
            code("""form a version = "1.0" { field x { type = number, validate { min = 10; max = 5 } } }"""),
        )
    }

    @Test
    fun `a minLength above a maxLength is E-BOUND-01`() {
        assertEquals(
            "E-BOUND-01",
            code("""form a version = "1.0" { field x { type = string, validate { minLength = 5; maxLength = 2 } } }"""),
        )
    }

    @Test
    fun `a range inside the type's bound is accepted`() {
        assertEquals(
            null,
            code("""form a version = "1.0" { field x { type = number(1..10), validate { min = 2; max = 8 } } }"""),
        )
    }

    @Test
    fun `a max above the type's bound is E-BOUND-02`() {
        assertEquals(
            "E-BOUND-02",
            code("""form a version = "1.0" { field x { type = number(1..10), validate { max = 20 } } }"""),
        )
    }

    @Test
    fun `a min above the type's bound is E-BOUND-03`() {
        assertEquals(
            "E-BOUND-03",
            code("""form a version = "1.0" { field x { type = number(1..10), validate { min = 20 } } }"""),
        )
    }

    @Test
    fun `a repeat whose min is above its max is E-BOUND-05`() {
        assertEquals(
            "E-BOUND-05",
            code("""form a version = "1.0" { repeat r { min = 5, max = 2 } }"""),
        )
    }

    @Test
    fun `a repeat inside its own range is accepted`() {
        assertEquals(
            null,
            code("""form a version = "1.0" { repeat r { min = 1, max = 5 } }"""),
        )
    }

    @Test
    fun `a pattern the engine cannot compile is E-BOUND-04`() {
        assertEquals(
            "E-BOUND-04",
            code("""form a version = "1.0" { field x { type = string, validate { pattern = "[" } } }"""),
        )
    }

    @Test
    fun `a pattern of the dialect is accepted`() {
        assertEquals(
            null,
            code("""form a version = "1.0" { field x { type = string, validate { pattern = "^[A-Za-z ]+$" } } }"""),
        )
    }

    @Test
    fun `the dialect refuses backreferences and lookaround`() {
        assertFalse(PatternDialect.check("""(\w+)\s\1""").ok)
        assertFalse(PatternDialect.check("""(?=abc)""").ok)
        assertFalse(PatternDialect.check("""(?<=abc)""").ok)
        assertTrue(PatternDialect.check("""[a-z]{2,4}(\d+)?""").ok)
    }
}
