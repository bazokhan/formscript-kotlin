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
        val expectedTree = normalize(JsonReader.parse(expected))
        val actual = outputDocument(output)
        return Triple(
            expectedTree == actual,
            expected,
            if (expectedTree == actual) expected else actual.toString(),
        )
    }
}

/** The output document as the JSON model, so it can be compared with a fixture. */
private fun outputDocument(output: Map<String, Any?>): Json =
    Json.Obj(output.mapValues { (_, value) -> jsonValue(value) })

private fun jsonValue(value: Any?): Json = when (value) {
    null -> Json.Null
    is String -> Json.Str(value)
    is Boolean -> Json.Flag(value)
    is java.math.BigDecimal -> Json.Num(value.stripTrailingZeros().toPlainString())
    is Int -> Json.Num(value.toString())
    is Long -> Json.Num(value.toString())
    is List<*> -> Json.Arr(value.map { jsonValue(it) })
    is Map<*, *> -> Json.Obj(value.entries.associate { (key, entry) -> key.toString() to jsonValue(entry) })
    else -> Json.Str(value.toString())
}

/** Numbers are compared by value, so 1.50 and 1.5 are the same number. */
private fun normalize(tree: Json): Json = when (tree) {
    is Json.Obj -> Json.Obj(tree.entries.mapValues { (_, value) -> normalize(value) })
    is Json.Arr -> Json.Arr(tree.items.map { normalize(it) })
    is Json.Num -> Json.Num(java.math.BigDecimal(tree.text).stripTrailingZeros().toPlainString())
    else -> tree
}
