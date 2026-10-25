package io.trugraph.formscript

import io.trugraph.formscript.engine.Applicability
import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.RepeatMutation
import io.trugraph.formscript.runtime.Value
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The applicability of the entities a repeat holds, as Spec-9.12 states it.
 *
 * An element added to a repeat is a new instance of every entity the repeat holds, so
 * the guard of each of them is read in that element.
 */
class RepeatApplicabilityTest {

    private fun engineOf(source: String): Engine = Engine(FormScript.parse(source))

    private val GUARDED = """
        form demo version = "1.0" {
          field flag { type = boolean }
          repeat rows {
            field name { type = string }
            field extra { type = string, when = flag }
          }
          output { rows: array }
        }
    """

    @Test
    fun `reads the guard of an element that is added`() {
        val engine = engineOf(GUARDED)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        assertEquals(Applicability.INAPPLICABLE, engine.stateOf(listOf("rows", "0", "extra"))?.applicability)
        assertEquals(mapOf("rows" to listOf(mapOf("name" to null))), engine.output())
    }

    @Test
    fun `reads the guard of an element that is added after the answer it reads was known`() {
        val engine = engineOf(GUARDED)
        engine.applyInput(listOf(Assignment(listOf("flag"), Value.Flag(false))))
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        assertEquals(Applicability.INAPPLICABLE, engine.stateOf(listOf("rows", "0", "extra"))?.applicability)
        assertEquals(mapOf("rows" to listOf(mapOf("name" to null))), engine.output())
    }

    @Test
    fun `applies the guard again when the answer it reads changes`() {
        val engine = engineOf(GUARDED)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.applyInput(listOf(Assignment(listOf("flag"), Value.Flag(true))))
        assertEquals(Applicability.APPLICABLE, engine.stateOf(listOf("rows", "0", "extra"))?.applicability)
        assertEquals(mapOf("rows" to listOf(mapOf("name" to null, "extra" to null))), engine.output())
    }

    @Test
    fun `reads a guard that names a sibling of the element`() {
        val engine = engineOf(
            """
            form demo version = "1.0" {
              repeat rows {
                field name { type = string }
                field extra { type = string, when = len(name) > 0 }
              }
              output { rows: array }
            }
            """,
        )
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        assertEquals(Applicability.INAPPLICABLE, engine.stateOf(listOf("rows", "0", "extra"))?.applicability)
        engine.applyInput(listOf(Assignment(listOf("rows", "0", "name"), Value.Text("x"))))
        assertEquals(Applicability.APPLICABLE, engine.stateOf(listOf("rows", "0", "extra"))?.applicability)
    }

    @Test
    fun `reads the guard of every element, not only of the first`() {
        val engine = engineOf(
            """
            form demo version = "1.0" {
              repeat rows {
                field name { type = string }
                field extra { type = string, when = len(name) > 0 }
              }
              output { rows: array }
            }
            """,
        )
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.applyInput(listOf(Assignment(listOf("rows", "0", "name"), Value.Text("x"))))
        assertEquals(Applicability.APPLICABLE, engine.stateOf(listOf("rows", "0", "extra"))?.applicability)
        assertEquals(Applicability.INAPPLICABLE, engine.stateOf(listOf("rows", "1", "extra"))?.applicability)
        assertEquals(
            mapOf("rows" to listOf(mapOf("name" to "x", "extra" to null), mapOf("name" to null))),
            engine.output(),
        )
    }
}
