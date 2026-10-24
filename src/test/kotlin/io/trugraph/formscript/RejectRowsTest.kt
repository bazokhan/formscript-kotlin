package io.trugraph.formscript

import io.trugraph.formscript.analysis.RejectHarness
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The reject rows of §18.2, run against this implementation.
 *
 * A row is checked when the runtime is the component to decide it: the lexer, the
 * parser, or the analyzer. The rows that need the symbol table, the cycle detector,
 * the cost analyser or the output resolver are listed separately, so what is still
 * missing is written down rather than hidden.
 */
class RejectRowsTest {

    @Test
    fun `every reject row the runtime decides is rejected with the right code`() {
        val rows = Fixtures.load().conformance.mustReject
        val decided = rows.filter { it.code !in UNDECIDED }
        assertTrue(decided.isNotEmpty(), "the fixture carries no reject rows")
        val failures = decided.mapNotNull { row ->
            val actual = RejectHarness.firstError(row.input)
            if (actual == row.code) null else "${row.input} — expected ${row.code}, got ${actual ?: "(accepted)"}"
        }
        assertTrue(
            failures.isEmpty(),
            "${failures.size} of ${decided.size} reject rows failed:\n${failures.joinToString("\n")}",
        )
    }

    @Test
    fun `the reject rows the runtime cannot yet decide are listed`() {
        val rows = Fixtures.load().conformance.mustReject
        val pending = rows.mapNotNull { row ->
            val actual = RejectHarness.firstError(row.input)
            if (actual == row.code) null else row.code
        }.distinct().sorted()
        assertEquals(
            UNDECIDED,
            pending,
            "the set of reject rows this runtime does not yet decide has changed",
        )
    }

    private companion object {
        /**
         * The codes this runtime cannot decide yet: the symbol table (`E-REF-01`), the
         * cycle detector (`E-CYCLE-01`), the cost analyser (`E-COST-01`) and the output
         * resolver (`E-OUT-01`).
         */
        val UNDECIDED = listOf("E-COST-01", "E-CYCLE-01", "E-OUT-01", "E-REF-01")
    }
}
