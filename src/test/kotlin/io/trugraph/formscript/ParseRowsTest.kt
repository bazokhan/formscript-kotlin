package io.trugraph.formscript

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The parse rows of §18.1, run against this implementation.
 *
 * The rows come from the specification's own fixtures, not from this repository, so a
 * row that fails is a disagreement with the specification rather than with a test.
 */
class ParseRowsTest {

    @Test
    fun `every parse row of the specification parses`() {
        val rows = Fixtures.load().conformance.mustParse
        assertTrue(rows.isNotEmpty(), "the fixture carries no parse rows")
        val failures = rows.mapNotNull { source ->
            try {
                FormScript.parse(source)
                null
            } catch (error: FormScriptException) {
                "${error.code}: ${error.detail} — in: ${source.replace("\n", " ")}"
            }
        }
        assertTrue(failures.isEmpty(), "${failures.size} of ${rows.size} parse rows failed:\n${failures.joinToString("\n")}")
    }

    @Test
    fun `the flagship document parses`() {
        val flagship = Fixtures.load().conformance.flagship
        val document = FormScript.parse(flagship)
        assertEquals("loan_application", document.form.name)
        assertEquals("1.0", document.form.version)
        assertEquals("Loan application", document.form.metadata.first { it.first == "title" }.second)
    }
}
