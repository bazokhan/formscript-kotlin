package io.trugraph.formscript

import io.trugraph.formscript.analysis.RejectHarness
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The symbol table and the dependency graph: a name must refer to something that
 * exists, and the computed values must not form a cycle.
 */
class SymbolTableTest {

    private fun code(document: String): String? = RejectHarness.firstError(document)

    @Test
    fun `a name that refers to nothing is E-REF-01`() {
        assertEquals(
            "E-REF-01",
            code("""form a version = "1.0" { field x { type = string, value = undefined_ref } }"""),
        )
    }

    @Test
    fun `a name that refers to a declared field is accepted`() {
        assertNull(
            code(
                """form a version = "1.0" { field b { type = number } field x { type = number, value = b } }""",
            ),
        )
    }

    @Test
    fun `a name that refers to a nested field is accepted`() {
        assertNull(
            code(
                """form a version = "1.0" { group g { field b { type = number } } field x { type = number, value = g.b } }""",
            ),
        )
    }

    @Test
    fun `a member of an object is accepted`() {
        assertNull(
            code(
                """form a version = "1.0" { source s { type = object { rate: number } } field x { type = number, value = s.rate } }""",
            ),
        )
    }

    @Test
    fun `two values that read each other are a cycle`() {
        assertEquals(
            "E-CYCLE-01",
            code(
                """form a version = "1.0" { field a { type = number, value = b } field b { type = number, value = a } }""",
            ),
        )
    }

    @Test
    fun `a value that reads itself is a cycle`() {
        assertEquals(
            "E-CYCLE-01",
            code("""form a version = "1.0" { field a { type = number, value = a } }"""),
        )
    }

    @Test
    fun `a chain of values that ends in itself is a cycle`() {
        assertEquals(
            "E-CYCLE-01",
            code(
                """form a version = "1.0" { field a { type = number, value = b } field b { type = number, value = c } field c { type = number, value = a } }""",
            ),
        )
    }

    @Test
    fun `a chain of values that ends in a plain value is accepted`() {
        assertNull(
            code(
                """form a version = "1.0" { field b { type = number } field a { type = number, value = b } field c { type = number, value = a } }""",
            ),
        )
    }
}
