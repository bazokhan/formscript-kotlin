package io.trugraph.formscript

import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Content
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.RepeatMutation
import io.trugraph.formscript.engine.serialisedValue
import io.trugraph.formscript.runtime.Value
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The snapshot of §8.10: the state of a form at a moment, and the restore of it.
 *
 * The snapshot is the reason `state` exists, so it is judged by what it can do:
 * a form that is filled in, saved, and restored on another machine must come
 * back exactly as it was.
 */
class SnapshotTest {

    private fun engineOf(source: String): Engine = Engine(FormScript.parse(source))

    private val SIMPLE = """
        form demo version = "1.0" {
          field name { type = string }
          field age { type = integer }
          output { name: string, age: integer }
        }
    """

    @Test
    fun `exports the content of every field`() {
        val engine = engineOf(SIMPLE)
        engine.applyInput(listOf(Assignment(listOf("name"), Value.Text("Ada"))))
        val snapshot = engine.exportSnapshot()
        val name = snapshot.fields.first { it.path == "name" }
        assertEquals(Content.VALUE, name.content)
        assertTrue(name.touched)
        assertEquals("Ada", name.value)
        val age = snapshot.fields.first { it.path == "age" }
        assertEquals(Content.EMPTY, age.content)
        assertFalse(age.touched)
    }

    @Test
    fun `restores a snapshot to the state it describes`() {
        val engine = engineOf(SIMPLE)
        engine.applyInput(listOf(Assignment(listOf("name"), Value.Text("Ada"))))
        val snapshot = engine.exportSnapshot()

        val restored = engineOf(SIMPLE)
        val result = restored.restore(snapshot)
        assertTrue(result.committed)
        assertEquals(Value.Text("Ada"), restored.valueOf(listOf("name")))
        assertTrue(restored.stateOf(listOf("name"))?.touched == true)
    }

    @Test
    fun `restores a date as the text it was entered as`() {
        val source = """
            form demo version = "1.0" {
              field d { type = date }
              output { d: date }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(Assignment(listOf("d"), Value.Text("2024-01-01"))))
        assertEquals(mapOf("d" to "2024-01-01"), engine.output())

        val restored = engineOf(source)
        restored.restore(engine.exportSnapshot())
        assertEquals(mapOf("d" to "2024-01-01"), restored.output())
    }

    @Test
    fun `rejects a snapshot of another version`() {
        val engine = engineOf(SIMPLE)
        val snapshot = engine.exportSnapshot().copy(version = "2.0")
        val result = engine.restore(snapshot)
        assertFalse(result.committed)
        assertEquals("E-VER-01", result.diagnostics.first().code)
    }

    @Test
    fun `rejects a snapshot of another profile`() {
        val engine = engineOf(SIMPLE)
        val snapshot = engine.exportSnapshot().copy(profile = "other-2026.1")
        val result = engine.restore(snapshot)
        assertFalse(result.committed)
        assertEquals("E-VER-01", result.diagnostics.first().code)
    }

    @Test
    fun `restores the size of a repeat`() {
        val source = """
            form demo version = "1.0" {
              repeat dependants {
                field name { type = string }
              }
              output { dependants: array of object { name: string } }
            }
        """
        val engine = engineOf(source)
        engine.mutateRepeat(listOf("dependants"), RepeatMutation.Add)
        engine.mutateRepeat(listOf("dependants"), RepeatMutation.Add)
        engine.applyInput(listOf(Assignment(listOf("dependants", "1", "name"), Value.Text("Grace"))))
        val snapshot = engine.exportSnapshot()
        assertEquals(2, snapshot.repeats.first { it.path == "dependants" }.count)

        val restored = engineOf(source)
        restored.restore(snapshot)
        assertEquals(Value.Text("Grace"), restored.stateOf(listOf("dependants", "1", "name"))?.value)
    }

    @Test
    fun `restores the held member of a relation`() {
        val source = """
            form demo version = "1.0" {
              relation price {
                hold net, gross = net * 1.2
              }
              field net { type = number }
              field gross { type = number }
              output { net: number, gross: number }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(Assignment(listOf("net"), Value.Text("10"))))
        val snapshot = engine.exportSnapshot()
        assertEquals("net", snapshot.relations.first { it.name == "price" }.held)

        val restored = engineOf(source)
        restored.restore(snapshot)
        val gross = io.trugraph.formscript.runtime.numericValue(restored.valueOf(listOf("gross")))
        assertEquals(0, java.math.BigDecimal("12").compareTo(gross))
    }

    @Test
    fun `recomputes the validity in the restored transaction`() {
        val source = """
            form demo version = "1.0" {
              field age { type = integer, validate { min = 18 } }
              output { age: integer }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(Assignment(listOf("age"), Value.Text("12"))))
        val snapshot = engine.exportSnapshot()

        val restored = engineOf(source)
        val result = restored.restore(snapshot)
        assertTrue(result.committed)
        assertFalse(result.validity?.valid ?: true)
        assertEquals(listOf("age"), result.validity?.invalidFields?.map { it.joinToString(".") })
    }

    @Test
    fun `gives a host a number, and writes it in its canonical decimal form`() {
        val source = """
            form demo version = "1.0" {
              field amount { type = number }
              output { amount: number }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(Assignment(listOf("amount"), Value.Text("5.0"))))
        val snapshot = engine.exportSnapshot()
        val value = snapshot.fields.first { it.path == "amount" }.value
        // A host reads a value of the declared type, exact and not rounded
        // (FORM-70), and the canonical decimal text belongs to the document
        // (Spec-4.36). The two are asserted apart so neither can drift into the
        // other.
        assertEquals(0, (value as BigDecimal).compareTo(BigDecimal("5")))
        assertEquals("5", serialisedValue(value))
    }

    @Test
    fun `restores a value that was written as text into a number`() {
        val source = """
            form demo version = "1.0" {
              field amount { type = number }
              output { amount: number }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(Assignment(listOf("amount"), Value.Text("12.5"))))
        val snapshot = engine.exportSnapshot()

        val restored = engineOf(source)
        restored.restore(snapshot)
        assertEquals(io.trugraph.formscript.runtime.numericValue(restored.valueOf(listOf("amount"))), java.math.BigDecimal("12.5"))
    }
}
