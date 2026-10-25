package io.trugraph.formscript

import io.trugraph.formscript.analysis.DocumentAnalyzer
import io.trugraph.formscript.ast.Includes
import io.trugraph.formscript.ast.SourceResolver
import io.trugraph.formscript.engine.Engine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A resolver over the documents of a case, held in memory. */
private class CaseResolver(private val files: Map<String, String>) : SourceResolver {
    override fun resolve(from: String, target: String): String = canonical(from, target)

    override fun read(path: String): String? = files[path]
}

/** A canonical path, resolved the way a file system would resolve it. */
private fun canonical(from: String, target: String): String {
    val base = from.substringBeforeLast('/', "")
    val parts = "$base/$target".split('/')
    val out = mutableListOf<String>()
    for (part in parts) {
        if (part.isEmpty() || part == ".") continue
        if (part == "..") {
            if (out.isNotEmpty()) out.removeAt(out.size - 1)
            continue
        }
        out.add(part)
    }
    return out.joinToString("/")
}

/**
 * The §18.7 rows: the cases that need more than one document.
 *
 * A row that holds in one implementation and in none of the others is not
 * conformance, so the second runtime runs the rows against the same documents.
 */
class IncludeRowsTest {

    @Test
    fun `every multi-document row holds`() {
        val cases = Fixtures.load().includes
        assertTrue(cases.isNotEmpty(), "the published fixtures carry no multi-document rows")

        val failures = mutableListOf<String>()
        for (case in cases) {
            val outcome = run(case)
            if (!outcome.first) failures.add("${case.name}: expected ${outcome.second}, got ${outcome.third}")
        }

        assertEquals(emptyList<String>(), failures)
    }

    /** Runs one row: whether it held, what it expected, and what it got. */
    private fun run(case: IncludeCase): Triple<Boolean, String, String> {
        val main = "${case.name}/main.forms"
        val source = case.files[main] ?: return Triple(false, "the document main.forms", "it is missing")

        val document = FormScript.parse(source)
        val resolver = CaseResolver(case.files)
        val resolution = Includes.resolve(document, main, resolver)

        if (case.expectation == "rejected") {
            val code = resolution.diagnostics.firstOrNull()?.code
            return Triple(code == case.code, case.code ?: "", code ?: "(no diagnostics)")
        }

        if (resolution.diagnostics.isNotEmpty()) {
            val codes = resolution.diagnostics.joinToString(", ") { it.code }
            return Triple(false, "no error while resolving the includes", codes)
        }

        val analyzer = DocumentAnalyzer()
        val analysis = analyzer.analyze(resolution.document)
        val errors = analysis.filter { it.severity == "error" }
        if (errors.isNotEmpty()) {
            return Triple(false, "no semantic error", errors.joinToString(", ") { it.code })
        }

        val output = Engine(resolution.document).submit().output
        if (output == null) return Triple(false, "an output document", "none")

        if (case.expectation == "output-key") {
            val key = case.path ?: ""
            return Triple(
                output.containsKey(key),
                key,
                output.keys.joinToString(", "),
            )
        }

        val expected = case.json ?: ""
        return Triple(expected == output.toString(), expected, output.toString())
    }
}
