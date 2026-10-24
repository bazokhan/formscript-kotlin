package io.trugraph.formscript

import io.trugraph.formscript.analysis.ConformanceHarness
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The evaluation rows of §18.3, run against this implementation.
 *
 * The rows come from the specification's own fixtures. A row that fails is a
 * disagreement with the specification, not with a test.
 */
class EvaluationRowsTest {

    @Test
    fun `every evaluation row of the specification holds`() {
        val rows = Fixtures.load().conformance.evaluation
        assertTrue(rows.isNotEmpty(), "the fixture carries no evaluation rows")
        val failures = rows.mapNotNull { row ->
            val outcome = ConformanceHarness.run(row)
            if (outcome.passed) null else "${row.expression} — expected ${outcome.expected}, got ${outcome.actual}"
        }
        assertTrue(
            failures.isEmpty(),
            "${failures.size} of ${rows.size} evaluation rows failed:\n${failures.joinToString("\n")}",
        )
    }
}
