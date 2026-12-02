package io.trugraph.formscript

import io.trugraph.formscript.ast.*
import io.trugraph.formscript.engine.buildFormModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/**
 * The shorthand layer of §4.17, checked as expansion: a shorthand document and
 * the long-form document given with it produce the same syntax tree (Spec-4.68),
 * so the assertions are equalities between spellings rather than snapshots.
 */
class ShorthandsTest {

    private fun bodyOf(source: String): List<Statement> = FormScript.parse(source).form.body.statements

    private fun errorOf(source: String): FormScriptException =
        assertThrows(FormScriptException::class.java) { FormScript.parse(source) }

    @Test
    fun `a positional type expands to a type attribute (Spec-4-63)`() {
        val shorthand = bodyOf(
            """
            form demo version = "1.0" {
              field age: integer
            }
            """.trimIndent(),
        )
        val longForm = bodyOf(
            """
            form demo version = "1.0" {
              field age { type = integer }
            }
            """.trimIndent(),
        )
        assertEquals(longForm, shorthand)
    }

    @Test
    fun `boolean flags expand to true attributes (Spec-4-64)`() {
        val shorthand = bodyOf(
            """
            form demo version = "1.0" {
              field name: string required readonly
            }
            """.trimIndent(),
        )
        val longForm = bodyOf(
            """
            form demo version = "1.0" {
              field name { type = string, required = true, readonly = true }
            }
            """.trimIndent(),
        )
        assertEquals(longForm, shorthand)
    }

    @Test
    fun `an inline label expands to a text entry and a t() label (Spec-4-65)`() {
        val shorthand = bodyOf(
            """
            form demo version = "1.0" {
              field age: integer "Age"
            }
            """.trimIndent(),
        )
        val longForm = bodyOf(
            """
            form demo version = "1.0" {
              text { "age": "Age" }
              field age { type = integer, label = t("age") }
            }
            """.trimIndent(),
        )
        assertEquals(longForm, shorthand)
    }

    @Test
    fun `inline-label keys come from the data path (Spec-4-65)`() {
        val statements = bodyOf(
            """
            form demo version = "1.0" {
              group applicant {
                field name: string "Name"
              }
            }
            """.trimIndent(),
        )
        val text = statements.filterIsInstance<TextStatement>().single()
        assertEquals("applicant.name", text.entries.single().key)
    }

    @Test
    fun `a section and a page stay out of the data path (Spec-4-65, Spec-7-14)`() {
        val statements = bodyOf(
            """
            form demo version = "1.0" {
              page "one" {
                section basics {
                  field email: string "Email"
                }
              }
            }
            """.trimIndent(),
        )
        val text = statements.filterIsInstance<TextStatement>().single()
        assertEquals("email", text.entries.single().key)
    }

    @Test
    fun `compact enum options expand to key equals key (Spec-4-66)`() {
        val shorthand = bodyOf(
            """
            form demo version = "1.0" {
              choice plan { type = enum(pro, free) }
            }
            """.trimIndent(),
        )
        val longForm = bodyOf(
            """
            form demo version = "1.0" {
              choice plan { type = enum("pro" = "pro", "free" = "free") }
            }
            """.trimIndent(),
        )
        assertEquals(longForm, shorthand)
    }

    @Test
    fun `the section 18 worked pair expands to the same syntax (Spec-4-68)`() {
        val shorthand = bodyOf(
            """
            form shorthand_a version = "1.1" {
              field name: string required "Full name"
              field age: integer(0..130) "Age"
            }
            """.trimIndent(),
        )
        val longForm = bodyOf(
            """
            form shorthand_a version = "1.1" {
              text {
                "name": "Full name",
                "age": "Age"
              }
              field name {
                type = string
                required = true
                label = t("name")
              }
              field age {
                type = integer(0..130)
                label = t("age")
              }
            }
            """.trimIndent(),
        )
        assertEquals(longForm, shorthand)
    }

    @Test
    fun `consecutive header-only fields need no separators (Spec-4-64)`() {
        val statements = bodyOf(
            """
            form demo version = "1.0" {
              field a: string
              field b: integer
              field c: string required
            }
            """.trimIndent(),
        )
        assertEquals(listOf("a", "b", "c"), statements.filterIsInstance<BlockDefinition>().map { it.name })
    }

    @Test
    fun `a page with a string name takes an inline label (Spec-4-8, Spec-4-65)`() {
        val statements = bodyOf(
            """
            form demo version = "1.0" {
              page "one" "First page" {
                field email: string
              }
            }
            """.trimIndent(),
        )
        val page = statements.filterIsInstance<BlockDefinition>().single { it.kind == BlockKind.PAGE }
        assertEquals("one", page.name)
    }

    @Test
    fun `a header type on a group is E-SYN-10`() {
        val error = errorOf(
            """
            form demo version = "1.0" {
              group applicant: string
            }
            """.trimIndent(),
        )
        assertEquals("E-SYN-10", error.code)
    }

    @Test
    fun `a second inline label is E-SYN-11`() {
        val error = errorOf(
            """
            form demo version = "1.0" {
              field age: integer "Age" "Years"
            }
            """.trimIndent(),
        )
        assertEquals("E-SYN-11", error.code)
    }

    @Test
    fun `an unknown word after the header is E-SYN-01`() {
        val error = errorOf(
            """
            form demo version = "1.0" {
              field age: integer bogus
            }
            """.trimIndent(),
        )
        assertEquals("E-SYN-01", error.code)
    }

    @Test
    fun `a header type repeated in the body is E-CONFLICT-07`() {
        val error = errorOf(
            """
            form demo version = "1.0" {
              field age: integer { type = string }
            }
            """.trimIndent(),
        )
        assertEquals("E-CONFLICT-07", error.code)
    }

    @Test
    fun `a flag repeated in the body is E-CONFLICT-08`() {
        val error = errorOf(
            """
            form demo version = "1.0" {
              field name: string required { required = false }
            }
            """.trimIndent(),
        )
        assertEquals("E-CONFLICT-08", error.code)
    }

    @Test
    fun `an inline label with a body label is E-CONFLICT-08`() {
        val error = errorOf(
            """
            form demo version = "1.0" {
              field age: integer "Age" { label = t("other") }
            }
            """.trimIndent(),
        )
        assertEquals("E-CONFLICT-08", error.code)
    }

    @Test
    fun `a synthesised key colliding with a written one is E-SYN-08 (Spec-4-65, Spec-4-38)`() {
        val error = errorOf(
            """
            form demo version = "1.0" {
              text { "age": "Taken" }
              field age: integer "Age"
            }
            """.trimIndent(),
        )
        assertEquals("E-SYN-08", error.code)
    }

    @Test
    fun `the long form keeps parsing (Spec-4-68)`() {
        val statements = bodyOf(
            """
            form demo version = "1.0" {
              field age {
                type = integer
                validate { required, min = 18 }
              }
              output { age: integer }
            }
            """.trimIndent(),
        )
        assertEquals(2, statements.size)
    }

    // ------------------------------------------------------------ derived output

    @Test
    fun `a form with no output block submits the full projection (Spec-4-67)`() {
        val model = buildFormModel(
            FormScript.parse(
                """
                form demo version = "1.0" {
                  field age: integer
                  field name: string
                  choice plan { type = enum(pro, free) }
                  repeat items { field qty: integer }
                }
                """.trimIndent(),
            ),
        )
        assertEquals(listOf("age", "name", "plan", "items", "items.qty"), model.output.map { it.path.joinToString(".") })
        assertEquals(ScalarType("integer"), model.output[0].type)
        assertEquals(ArrayType(null, AnyType), model.output[3].type)
    }

    @Test
    fun `a declared output block wins over the projection (Spec-4-67, Spec-4-33)`() {
        val model = buildFormModel(
            FormScript.parse(
                """
                form demo version = "1.0" {
                  field age: integer
                  field name: string
                  output { name: string }
                }
                """.trimIndent(),
            ),
        )
        assertEquals(listOf("name"), model.output.map { it.path.joinToString(".") })
    }
}
