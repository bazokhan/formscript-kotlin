package io.trugraph.formscript

import io.trugraph.formscript.analysis.RejectHarness
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The output resolver of §8 and the cost model of §6.6.
 */
class OutputAndCostTest {

    private fun code(document: String): String? = RejectHarness.firstError(document)

    @Test
    fun `an output path that names nothing is E-OUT-01`() {
        assertEquals(
            "E-OUT-01",
            code("""form a version = "1.0" { output { nosuchfield: string } }"""),
        )
    }

    @Test
    fun `an output path that names a field is accepted`() {
        assertNull(
            code("""form a version = "1.0" { field x { type = string } output { x: string } }"""),
        )
    }

    @Test
    fun `an output path that names a nested field is accepted`() {
        assertNull(
            code(
                """form a version = "1.0" { group g { field x { type = string } } output { g.x: string } }""",
            ),
        )
    }

    @Test
    fun `an iteration over an unbounded collection is E-COST-01`() {
        assertEquals(
            "E-COST-01",
            code(
                """form a version = "1.0" { field big { type = array } field x { type = array, value = map(i in big, i) } }""",
            ),
        )
        assertEquals(
            "E-COST-01",
            code(
                """form a version = "1.0" { field big { type = array of string } field x { type = integer, value = count(i in big, i) } }""",
            ),
        )
    }

    @Test
    fun `an iteration over a bounded collection is accepted`() {
        assertNull(
            code(
                """form a version = "1.0" { field big { type = array(1..10) of string } field x { type = integer, value = count(i in big, i) } }""",
            ),
        )
    }
}
