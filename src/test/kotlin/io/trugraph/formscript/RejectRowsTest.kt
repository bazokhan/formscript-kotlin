package io.trugraph.formscript

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The reject rows of §18.2, run against this implementation.
 *
 * A row is only checked when the front end is the component that decides it. The rows
 * that need the symbol table, the type checker or the cost analyser are listed
 * separately, so the list of what is still missing is written down rather than hidden.
 */
class RejectRowsTest {

    @Test
    fun `every reject row the front end decides is rejected with the right code`() {
        val rows = Fixtures.load().conformance.mustReject
        assertTrue(rows.isNotEmpty(), "the fixture carries no reject rows")
        val decided = rows.filter { it.code in FRONT_END_CODES }
        val failures = decided.mapNotNull { row ->
            try {
                FormScript.parse(row.input)
                "the row was accepted but should have been rejected with ${row.code}: ${row.input}"
            } catch (error: FormScriptException) {
                if (error.code == row.code) null else "the row was rejected with ${error.code} instead of ${row.code}: ${row.input}"
            }
        }
        assertTrue(failures.isEmpty(), "${failures.size} of ${decided.size} decided reject rows failed:\n${failures.joinToString("\n")}")
    }

    @Test
    fun `the reject rows the front end cannot yet decide are listed`() {
        val rows = Fixtures.load().conformance.mustReject
        val pending = rows.filter { it.code !in FRONT_END_CODES }.map { it.code }.distinct().sorted()
        assertEquals(
            listOf(
                "E-BOUND-01", "E-BOUND-04", "E-BOUND-05", "E-CONFLICT-01", "E-CONFLICT-06",
                "E-COST-01", "E-CYCLE-01", "E-OUT-01", "E-PROP-07", "E-PROP-08", "E-REF-01",
                "E-TYPE-01", "E-TYPE-02", "E-TYPE-06",
            ),
            pending,
            "the set of reject rows the front end does not yet decide has changed",
        )
    }

    private companion object {
        /** The codes the lexer and the parser decide on their own. */
        val FRONT_END_CODES = setOf("E-LEX-01", "E-LEX-02", "E-LEX-03", "E-SYN-01", "E-SYN-04", "E-SYN-06", "E-SYN-08")
    }
}
