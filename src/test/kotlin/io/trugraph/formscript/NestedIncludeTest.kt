package io.trugraph.formscript

import io.trugraph.formscript.analysis.DocumentAnalyzer
import io.trugraph.formscript.ast.Includes
import io.trugraph.formscript.ast.SourceResolver
import io.trugraph.formscript.engine.Engine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A resolver over the documents of a test, held in memory. */
private class NestedResolver(private val files: Map<String, String>) : SourceResolver {
    override fun resolve(from: String, target: String): String = nestedCanonical(from, target)

    override fun read(path: String): String? = files[path]
}

/** A canonical path, resolved the way a file system would resolve it. */
private fun nestedCanonical(from: String, target: String): String {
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

private const val ADDRESS = """form address version = "1.0" {
  field street { type = string }
}
"""

/**
 * An include written inside a block merges its module at that level (§4.15).
 *
 * The rule is Spec-4.53: the declarations of the module take the path of the
 * scope the include was written in, and a section introduces no data level.
 */
class NestedIncludeTest {

    @Test
    fun `an include inside a group merges the module under that group`() {
        val output = outputOf(
            """form loan version = "1.0" {
  group applicant {
    include "./address.forms"
  }
  output { applicant.street: string }
}
""",
        )
        assertEquals(setOf("applicant.street"), output)
    }

    @Test
    fun `an aliased include inside a group merges the module under the alias`() {
        val output = outputOf(
            """form loan version = "1.0" {
  group applicant {
    include "./address.forms" as addr
  }
  output { applicant.addr.street: string }
}
""",
        )
        assertEquals(setOf("applicant.addr.street"), output)
    }

    @Test
    fun `an include inside a section keeps the path of the scope around it`() {
        val output = outputOf(
            """form loan version = "1.0" {
  section details {
    include "./address.forms"
  }
  output { street: string }
}
""",
        )
        assertEquals(setOf("street"), output)
    }

    @Test
    fun `the edge records the scope the include was written in`() {
        val document = FormScript.parse(
            """form loan version = "1.0" {
  group applicant {
    include "./address.forms" as addr
  }
}
""",
        )
        val resolution = Includes.resolve(document, "main.forms", NestedResolver(mapOf("address.forms" to ADDRESS)))
        assertEquals(1, resolution.edges.size)
        val edge = resolution.edges.first()
        assertEquals("main.forms", edge.from)
        assertEquals("address.forms", edge.to)
        assertEquals(listOf("applicant"), edge.prefix)
        assertEquals("addr", edge.alias)
    }

    /** Resolves the includes of a document and returns the keys of its output document. */
    private fun outputOf(source: String): Set<String> {
        val document = FormScript.parse(source)
        val resolution = Includes.resolve(document, "main.forms", NestedResolver(mapOf("address.forms" to ADDRESS)))
        assertTrue(resolution.diagnostics.isEmpty(), "the resolution reported ${resolution.diagnostics}")

        val analysis = DocumentAnalyzer().analyze(resolution.document)
        val errors = analysis.filter { it.severity == "error" }
        assertTrue(errors.isEmpty(), "the analysis reported ${errors.map { it.code }}")

        val output = Engine(resolution.document).submit().output
        assertTrue(output != null, "the document produced no output")
        return output!!.keys
    }
}
