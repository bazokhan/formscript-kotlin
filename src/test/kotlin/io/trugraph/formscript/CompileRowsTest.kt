package io.trugraph.formscript

import io.trugraph.formscript.analysis.DocumentAnalyzer
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The rows of §18.4, run against this implementation.
 *
 * A document of this section must parse and pass semantic analysis without an error,
 * so it exercises the analyzer as well as the parser.
 */
class CompileRowsTest {

    @Test
    fun `every document of the specification compiles`() {
        val rows = Fixtures.load().conformance.mustCompile
        assertTrue(rows.isNotEmpty(), "the fixture carries no must-compile rows")
        val failures = rows.mapNotNull { source ->
            val document = try {
                FormScript.parse(source)
            } catch (error: FormScriptException) {
                return@mapNotNull "${error.code}: ${error.detail}"
            }
            val diagnostics = DocumentAnalyzer().analyze(document).filter { it.severity == "error" }
            if (diagnostics.isEmpty()) {
                null
            } else {
                diagnostics.joinToString("; ") { "${it.code}: ${it.message}" }
            }
        }
        assertTrue(
            failures.isEmpty(),
            "${failures.size} of ${rows.size} documents failed to compile:\n${failures.joinToString("\n")}",
        )
    }
}
