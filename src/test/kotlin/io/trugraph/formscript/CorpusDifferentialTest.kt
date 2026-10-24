package io.trugraph.formscript

import io.trugraph.formscript.analysis.DocumentAnalyzer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The corpus, run through this runtime and compared with the first implementation.
 *
 * The corpus is the differential instrument: the same converted forms go through
 * two independent runtimes, and a disagreement is a disagreement about the
 * language, not about a test.
 */
class CorpusDifferentialTest {

    @Test
    fun `every converted form of the corpus parses`() {
        val documents = Fixtures.load().corpusForms
        assertTrue(documents.isNotEmpty(), "the fixture carries no converted forms")
        val failures = documents.mapNotNull { document ->
            try {
                FormScript.parse(document.source)
                null
            } catch (error: FormScriptException) {
                "${document.id}: ${error.code}: ${error.detail}"
            }
        }
        assertTrue(
            failures.isEmpty(),
            "${failures.size} of ${documents.size} converted forms failed to parse:\n" +
                failures.take(20).joinToString("\n"),
        )
    }

    @Test
    fun `every converted form of the corpus reaches the same verdict`() {
        val documents = Fixtures.load().corpusForms
        assertTrue(documents.isNotEmpty(), "the fixture carries no converted forms")
        val failures = documents.mapNotNull { document ->
            val parsed = try {
                FormScript.parse(document.source)
            } catch (error: FormScriptException) {
                return@mapNotNull "${document.id}: the first implementation reports " +
                    "${document.errors.map { it.code }}, this one reports ${error.code}"
            }
            val diagnostics = DocumentAnalyzer().analyze(parsed).filter { it.severity == "error" }
            val expected = document.errors.map { it.code }.sorted()
            val actual = diagnostics.map { it.code }.sorted()
            if (expected == actual) {
                null
            } else {
                "${document.id}: the first implementation reports $expected, this one reports $actual"
            }
        }
        assertTrue(
            failures.isEmpty(),
            "${failures.size} of ${documents.size} converted forms disagree:\n" +
                failures.take(20).joinToString("\n"),
        )
    }

    @Test
    fun `the corpus of this fixture is the corpus of the other fixture`() {
        val fixtures = Fixtures.load()
        val forms = fixtures.corpusForms.map { it.id }
        val corpus = fixtures.corpus.map { it.id }
        assertEquals(corpus.size, forms.size, "the two corpus fixtures hold a different number of forms")
        assertEquals(corpus.sorted(), forms.sorted(), "the two corpus fixtures name different forms")
    }
}
