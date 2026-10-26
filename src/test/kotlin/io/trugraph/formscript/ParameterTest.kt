package io.trugraph.formscript

import io.trugraph.formscript.analysis.DocumentAnalyzer
import io.trugraph.formscript.ast.Includes
import io.trugraph.formscript.ast.SourceResolver
import io.trugraph.formscript.engine.Engine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A resolver over the documents of a test, held in memory. */
private class ParameterResolver(private val files: Map<String, String>) : SourceResolver {
    override fun resolve(from: String, target: String): String = parameterCanonical(from, target)

    override fun read(path: String): String? = files[path]
}

/** A canonical path, resolved the way a file system would resolve it. */
private fun parameterCanonical(from: String, target: String): String {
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

private const val MODULE = """form address version = "1.0" {
  param street_default = "Main Street"
  field street {
    type = string
    default = street_default
  }
}
"""

/**
 * A parameter of a module, and the value the including form gives it (§4.16).
 *
 * The value is substituted when the module is merged, so the merged form
 * contains no parameter and the runtime of the merged form is the runtime of
 * an ordinary form (Spec-4.59, Spec-4.62).
 */
class ParameterTest {

    @Test
    fun `a parameter takes the value the including form supplies`() {
        val output = outputOf(
            """form loan version = "1.0" {
  include "./address.forms" with { street_default = "High Street" }
  output { street: string }
}
""",
        )
        assertEquals(mapOf("street" to "High Street"), output)
    }

    @Test
    fun `a parameter keeps the value it declares when the including form supplies none`() {
        val output = outputOf(
            """form loan version = "1.0" {
  include "./address.forms"
  output { street: string }
}
""",
        )
        assertEquals(mapOf("street" to "Main Street"), output)
    }

    @Test
    fun `one module serves two uses with two values`() {
        val output = outputOf(
            """form loan version = "1.0" {
  include "./address.forms" as applicant with { street_default = "Applicant Street" }
  include "./address.forms" as employer with { street_default = "Employer Street" }
  output { applicant.street: string, employer.street: string }
}
""",
        )
        assertEquals(
            mapOf(
                "applicant.street" to "Applicant Street",
                "employer.street" to "Employer Street",
            ),
            output,
        )
    }

    @Test
    fun `a value may be the name of a parameter of the including document`() {
        val output = outputOf(
            """form loan version = "1.0" {
  param street_default = "Main Street"
  include "./address.forms" with { street_default = street_default }
  output { street: string }
}
""",
        )
        assertEquals(mapOf("street" to "Main Street"), output)
    }

    @Test
    fun `the merged form holds no parameter`() {
        val document = FormScript.parse(
            """form loan version = "1.0" {
  include "./address.forms" with { street_default = "High Street" }
}
""",
        )
        val resolution = Includes.resolve(document, "main.forms", ParameterResolver(mapOf("address.forms" to MODULE)))
        assertTrue(resolution.diagnostics.isEmpty(), "the resolution reported ${resolution.diagnostics}")
        assertTrue(!resolution.document.toString().contains("street_default"))

        val errors = DocumentAnalyzer().analyze(resolution.document).filter { it.severity == "error" }
        assertTrue(errors.isEmpty(), "the analysis reported ${errors.map { it.code }}")
    }

    @Test
    fun `a name the module does not declare is rejected`() {
        assertEquals("E-REF-05", firstCodeOf("""form loan version = "1.0" {
  include "./address.forms" with { street_label = "High Street" }
}
"""))
    }

    @Test
    fun `a parameter with no value at all is rejected`() {
        assertEquals(
            "E-REF-06",
            firstCodeOf(
                """form loan version = "1.0" {
  include "./address.forms"
}
""",
                module = """form address version = "1.0" {
  param street_default
  field street { type = string }
}
""",
            ),
        )
    }

    @Test
    fun `a value that is not a literal is rejected`() {
        assertEquals(
            "E-REF-08",
            firstCodeOf(
                """form loan version = "1.0" {
  field street { type = string }
  include "./address.forms" with { street_default = street }
}
""",
            ),
        )
    }

    @Test
    fun `a parameter whose name is also a declaration is rejected`() {
        assertEquals(
            "E-REF-07",
            firstCodeOf(
                """form loan version = "1.0" {
  include "./address.forms"
}
""",
                module = """form address version = "1.0" {
  param street = "Main Street"
  field street { type = string }
}
""",
            ),
        )
    }

    @Test
    fun `a parameter declared inside a block is a syntax error`() {
        val failure = runCatching {
            FormScript.parse(
                """form loan version = "1.0" {
  group g {
    param street_default = "Main Street"
  }
}
""",
            )
        }.exceptionOrNull()
        assertTrue(failure is FormScriptException, "the document was accepted")
        assertEquals("E-SYN-09", (failure as FormScriptException).code)
    }

    @Test
    fun `a document that declares parameters has not been composed`() {
        val document = FormScript.parse(
            """form loan version = "1.0" {
  param street_default = "Main Street"
  field street { type = string }
}
""",
        )
        val errors = DocumentAnalyzer().analyze(document).filter { it.severity == "error" }
        assertEquals(listOf("E-REF-09"), errors.map { it.code })
    }

    /** The code of the first diagnostic the resolution of a document reported. */
    private fun firstCodeOf(source: String, module: String = MODULE): String? {
        val document = FormScript.parse(source)
        val resolution = Includes.resolve(document, "main.forms", ParameterResolver(mapOf("address.forms" to module)))
        return resolution.diagnostics.firstOrNull()?.code
    }

    /** Resolves the includes of a document and returns its output document. */
    private fun outputOf(source: String): Map<String, Any?> {
        val document = FormScript.parse(source)
        val resolution = Includes.resolve(document, "main.forms", ParameterResolver(mapOf("address.forms" to MODULE)))
        assertTrue(resolution.diagnostics.isEmpty(), "the resolution reported ${resolution.diagnostics}")

        val analysis = DocumentAnalyzer().analyze(resolution.document)
        val errors = analysis.filter { it.severity == "error" }
        assertTrue(errors.isEmpty(), "the analysis reported ${errors.map { it.code }}")

        val output = Engine(resolution.document).submit().output
        assertTrue(output != null, "the document produced no output")
        return output!!
    }
}
