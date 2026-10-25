package io.trugraph.formscript

import io.trugraph.formscript.analysis.DeclarationKind
import io.trugraph.formscript.analysis.RejectHarness
import io.trugraph.formscript.analysis.buildScopes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The scope of a `state` block, and the duplicates of a scope, as Spec-8.7 states them. */
class StateScopeTest {

    private fun code(document: String): String? = RejectHarness.firstError(document)

    @Test
    fun `a state at the root reads the form's fields`() {
        assertNull(code("""form a version = "1.0" { field x { type = string } state draft { page = x } }"""))
    }

    @Test
    fun `a nested state is declared in the root scope`() {
        val scopes = buildScopes(FormScript.parse("""form a version = "1.0" { group g { state draft { page = "applicant" } } }"""))
        assertEquals(DeclarationKind.STATE, scopes.root.declarations["draft"]?.kind)
    }

    @Test
    fun `a field outside the group reads a nested state`() {
        assertNull(
            code(
                """form a version = "1.0" { group g { state draft { page = "applicant" } } field y { type = string, value = draft.page } }""",
            ),
        )
    }

    @Test
    fun `a nested state does not read the enclosing group's fields by name`() {
        assertEquals(
            "E-REF-01",
            code("""form a version = "1.0" { group g { field x { type = string } state draft { page = x } } }"""),
        )
    }

    @Test
    fun `two states of the same name are a duplicate`() {
        assertEquals(
            "E-REF-02",
            code(
                """form a version = "1.0" { group g { state draft { page = "one" } } group h { state draft { page = "two" } } }""",
            ),
        )
    }

    @Test
    fun `a state that shadows a field is a duplicate`() {
        assertEquals(
            "E-REF-02",
            code("""form a version = "1.0" { field name { type = string } state name { page = "applicant" } }"""),
        )
    }

    @Test
    fun `two fields of the same name are a duplicate`() {
        assertEquals(
            "E-REF-02",
            code("""form a version = "1.0" { field x { type = string } field x { type = string } }"""),
        )
    }
}
