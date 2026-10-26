package io.trugraph.formscript

import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Content
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.RepeatMutation
import io.trugraph.formscript.runtime.Value
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * The engine of §9, driven the way a host drives it.
 *
 * These are the runtime's own tests: the corpus differential says that two runtimes
 * agree about the forms of the corpus, and these say that this runtime behaves the way
 * the specification says a transaction behaves.
 */
class EngineTest {

    private fun engineOf(source: String): Engine = Engine(FormScript.parse(source))

    private fun assignment(path: List<String>, value: Value): Assignment = Assignment(path, value)

    private fun text(value: String): Value = Value.Text(value)

    private val SIMPLE = """
        form demo version = "1.0" {
          field age {
            type = integer
            validate { required, min = 18 }
          }
          field name { type = string }
          output { age: integer, name: string }
        }
    """

    // ------------------------------------------------------------ §9 — the transaction

    @Test
    fun `applies the input and marks the field touched`() {
        val engine = engineOf(SIMPLE)
        val result = engine.applyInput(listOf(assignment(listOf("age"), text("30"))))
        assertTrue(result.committed)
        assertEquals("30", result.output?.get("age"))
        assertTrue(engine.stateOf(listOf("age"))?.touched == true)
    }

    @Test
    fun `recomputes a derived field in the same transaction`() {
        val source = """
            form demo version = "1.0" {
              field gross { type = number }
              field net { type = number, value = gross / 2 }
              output { gross: number, net: number }
            }
        """
        val engine = engineOf(source)
        val result = engine.applyInput(listOf(assignment(listOf("gross"), text("12"))))
        assertEquals("6", result.output?.get("net"))
    }

    @Test
    fun `rejects a write to a derived field with a non-blocking notice`() {
        val source = """
            form demo version = "1.0" {
              field gross { type = number }
              field net { type = number, value = gross / 2 }
              output { gross: number, net: number }
            }
        """
        val engine = engineOf(source)
        val result = engine.applyInput(listOf(assignment(listOf("net"), text("99"))))
        assertTrue(result.committed)
        assertEquals(1, result.notices.size)
        assertEquals("E-STATE-01", result.diagnostics.first().code)
        assertNull(result.output?.get("net"))
    }

    @Test
    fun `omits an inapplicable field from the output document`() {
        val source = """
            form demo version = "1.0" {
              field gate { type = boolean }
              field name { type = string, when = gate }
              output { gate: boolean, name: string }
            }
        """
        val engine = engineOf(source)
        val result = engine.applyInput(listOf(assignment(listOf("gate"), Value.Flag(false))))
        assertTrue(result.output?.containsKey("name") == false)
    }

    @Test
    fun `produces no output document when a field is unparsed`() {
        val source = """
            form demo version = "1.0" {
              field age { type = integer }
              output { age: integer }
            }
        """
        val engine = engineOf(source)
        val result = engine.applyInput(listOf(assignment(listOf("age"), text("not a number"))))
        assertNull(result.output)
        assertEquals(Content.UNPARSED, engine.stateOf(listOf("age"))?.content)
    }

    @Test
    fun `keeps the raw input of an unparsed field`() {
        val source = """
            form demo version = "1.0" {
              field age { type = integer }
              output { age: integer }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("age"), text("not a number"))))
        assertEquals("not a number", engine.stateOf(listOf("age"))?.raw)
    }

    @Test
    fun `aborts with E-EVAL-07 when an error value reaches a non-field node`() {
        val source = """
            form demo version = "1.0" {
              field a { type = integer }
              field b { type = integer, when = a / 0 == 1 }
            }
        """
        val engine = engineOf(source)
        val result = engine.applyInput(listOf(assignment(listOf("a"), text("1"))))
        assertFalse(result.committed)
        assertTrue(result.diagnostics.map { it.code }.contains("E-EVAL-07"))
    }

    // ------------------------------------------------------------ §7.11, §9.12 — the repeats

    @Test
    fun `projects a repeat as an array of its elements`() {
        val source = """
            form demo version = "1.0" {
              repeat rows {
                field name { type = string }
              }
              output { rows: array }
            }
        """
        val engine = engineOf(source)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.applyInput(listOf(assignment(listOf("rows", "0", "name"), text("first"))))
        val rows = engine.output()?.get("rows") as List<*>
        assertEquals(1, rows.size)
        assertEquals("first", (rows[0] as Map<*, *>)["name"])
    }

    @Test
    fun `reindexes the elements after a removal`() {
        val source = """
            form demo version = "1.0" {
              repeat rows {
                field name { type = string }
              }
              output { rows: array }
            }
        """
        val engine = engineOf(source)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.applyInput(
            listOf(
                assignment(listOf("rows", "0", "name"), text("first")),
                assignment(listOf("rows", "1", "name"), text("second")),
            ),
        )
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Remove(0))
        val rows = engine.output()?.get("rows") as List<*>
        assertEquals(1, rows.size)
        assertEquals("second", (rows[0] as Map<*, *>)["name"])
    }

    @Test
    fun `numbers the elements of a repeat from one`() {
        val source = """
            form demo version = "1.0" {
              repeat rows {
                field at { type = integer, value = position() }
              }
              output { rows: array }
            }
        """
        val engine = engineOf(source)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        val rows = engine.output()?.get("rows") as List<*>
        assertEquals("1", (rows[0] as Map<*, *>)["at"])
        assertEquals("2", (rows[1] as Map<*, *>)["at"])
    }

    @Test
    fun `swaps two elements of a repeat`() {
        val source = """
            form demo version = "1.0" {
              repeat rows {
                field name { type = string }
              }
              output { rows: array }
            }
        """
        val engine = engineOf(source)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Add)
        engine.applyInput(
            listOf(
                assignment(listOf("rows", "0", "name"), text("first")),
                assignment(listOf("rows", "1", "name"), text("second")),
            ),
        )
        engine.mutateRepeat(listOf("rows"), RepeatMutation.Swap(0, 1))
        val rows = engine.output()?.get("rows") as List<*>
        assertEquals("second", (rows[0] as Map<*, *>)["name"])
        assertEquals("first", (rows[1] as Map<*, *>)["name"])
    }

    // ------------------------------------------------------------ §8.12 — the relations

    @Test
    fun `computes the computed member of a relation`() {
        val source = """
            form demo version = "1.0" {
              field net { type = number }
              field gross { type = number }
              relation price { hold net, gross = net * 1.2, net = gross / 1.2 }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("net"), text("10"))))
        assertEquals(
            BigDecimal("12.0").stripTrailingZeros().toPlainString(),
            (engine.valueOf(listOf("gross")) as Value.Fraction).value.stripTrailingZeros().toPlainString(),
        )
    }

    @Test
    fun `rejects two members of one relation and aborts the transaction`() {
        val source = """
            form demo version = "1.0" {
              field net { type = number }
              field gross { type = number }
              relation price { hold net, gross = net * 1.2, net = gross / 1.2 }
            }
        """
        val engine = engineOf(source)
        val result = engine.applyInput(
            listOf(
                assignment(listOf("net"), text("10")),
                assignment(listOf("gross"), text("12")),
            ),
        )
        assertFalse(result.committed)
        assertTrue(result.diagnostics.map { it.code }.contains("E-REL-02"))
    }

    // ------------------------------------------------------------ §10 — the validity

    @Test
    fun `is not submittable while a required field is empty`() {
        val engine = engineOf(SIMPLE)
        assertFalse(engine.validity().submittable)
        assertEquals(listOf("age"), engine.validity().firstFailing)
    }

    @Test
    fun `becomes submittable once the required field is answered`() {
        val engine = engineOf(SIMPLE)
        engine.applyInput(listOf(assignment(listOf("age"), text("30"))))
        assertTrue(engine.validity().submittable)
    }

    @Test
    fun `reports the first failing field in document order`() {
        val source = """
            form demo version = "1.0" {
              field first { type = string, validate { required } }
              field second { type = string, validate { required } }
            }
        """
        val engine = engineOf(source)
        assertEquals(listOf("first"), engine.validity().firstFailing)
    }

    @Test
    fun `reports a required field as a violation with E-VAL-01`() {
        val engine = engineOf(SIMPLE)
        val codes = engine.validity().violations.map { it.code }
        assertTrue(codes.contains("E-VAL-01"))
    }

    @Test
    fun `a field that is too small fails its bound`() {
        val engine = engineOf(SIMPLE)
        engine.applyInput(listOf(assignment(listOf("age"), text("12"))))
        val violation = engine.validity().violations.firstOrNull { it.messageKey == "validation.min" }
        assertTrue(violation != null)
    }

    @Test
    fun `exposes the form validity as the form valid path`() {
        val source = """
            form demo version = "1.0" {
              field age { type = integer, validate { required } }
              field ok { type = boolean, value = ${'$'}form.valid }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("age"), text("30"))))
        assertEquals(Value.Flag(false), engine.valueOf(listOf("ok")))
        engine.submit()
        assertEquals(Value.Flag(true), engine.valueOf(listOf("ok")))
    }

    @Test
    fun `blocks submission on a pending field under strict`() {
        val source = """
            form demo version = "1.0" {
              strict = true
              field gate { type = boolean }
              field age { type = integer, validate { required when gate } }
            }
        """
        val engine = engineOf(source)
        assertEquals(listOf(listOf("age")), engine.validity().pendingFields)
        assertFalse(engine.validity().submittable)
        assertTrue(engine.validity().valid)
    }

    @Test
    fun `reports a deferred constraint as E-VAL-05`() {
        val source = """
            form demo version = "1.0" {
              field gate { type = boolean }
              field age { type = integer, validate { required when gate } }
            }
        """
        val engine = engineOf(source)
        val result = engine.submit()
        assertTrue(result.deferred.map { it.code }.contains("E-VAL-05"))
    }

    @Test
    fun `an accepted constraint fails an unassigned boolean`() {
        val source = """
            form demo version = "1.0" {
              field consent { type = boolean, validate { accepted } }
            }
        """
        val engine = engineOf(source)
        val violation = engine.validity().violations.firstOrNull { it.code == "E-VAL-04" }
        assertTrue(violation != null)
        engine.applyInput(listOf(assignment(listOf("consent"), Value.Flag(true))))
        assertNull(engine.validity().violations.firstOrNull { it.code == "E-VAL-04" })
    }

    @Test
    fun `the choice set constrains the value`() {
        val source = """
            form demo version = "1.0" {
              field country { type = string, options = ["nl" = "Netherlands", "usa" = "United States"] }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("country"), Value.Text("de"))))
        assertEquals(listOf("E-VAL-02"), engine.validity().violations.map { it.code })
        assertEquals(listOf(listOf("country")), engine.validity().invalidFields)
    }

    @Test
    fun `a value among the option keys passes the choice set`() {
        val source = """
            form demo version = "1.0" {
              field country { type = string, options = ["nl" = "Netherlands", "usa" = "United States"] }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("country"), Value.Text("nl"))))
        assertTrue(engine.validity().violations.isEmpty())
        assertTrue(engine.validity().valid)
    }

    @Test
    fun `a cross-field constraint over an absent value is deferred`() {
        val source = """
            form demo version = "1.0" {
              field country { type = string }
              field confirm { type = string, validate { equal = country } }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("country"), Value.Text("nl"))))
        assertEquals(listOf(listOf("confirm")), engine.validity().pendingFields)
        assertTrue(engine.validity().deferred.any { it.code == "E-VAL-05" })
    }

    @Test
    fun `a warning does not invalidate the field`() {
        val source = """
            form demo version = "1.0" {
              field income { type = number, validate { warn max = 250_000 } }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("income"), text("300000"))))
        val judgement = engine.validity()
        val violation = judgement.violations.firstOrNull { it.code == "E-VAL-02" }
        assertTrue(violation != null, "the warning is not reported")
        assertEquals("warning", violation?.severity)
        assertTrue(judgement.invalidFields.isEmpty(), "a warning must not invalidate a field")
        assertTrue(judgement.valid)
        assertTrue(judgement.submittable)
    }

    @Test
    fun `the same constraint without the warning prefix does invalidate the field`() {
        val source = """
            form demo version = "1.0" {
              field income { type = number, validate { max = 250_000 } }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("income"), text("300000"))))
        val judgement = engine.validity()
        assertEquals(listOf(listOf("income")), judgement.invalidFields)
        assertFalse(judgement.submittable)
    }

    @Test
    fun `a violation is shown only after the field is touched`() {
        val engine = engineOf(SIMPLE)
        val result = engine.applyInput(listOf(assignment(listOf("name"), text("Ada"))))
        assertEquals(0, result.displayable.size)
    }

    // ------------------------------------------------------------ §6.37, §6.38 — the form state

    @Test
    fun `lists the fields that hold a value`() {
        val source = """
            form demo version = "1.0" {
              field name { type = string }
              field age { type = integer }
              field at { type = integer, value = 1 }
              field names { type = array, value = filledFields() }
            }
        """
        val engine = engineOf(source)
        val names = (engine.valueOf(listOf("names")) as Value.Items).items
        assertEquals(listOf(Value.Text("at")), names)
    }

    @Test
    fun `says whether a field is active`() {
        val source = """
            form demo version = "1.0" {
              field gate { type = boolean }
              field name { type = string, when = gate }
              field active { type = boolean, value = isActive(["name"]) }
            }
        """
        val engine = engineOf(source)
        assertEquals(Value.Flag(false), engine.valueOf(listOf("active")))
        engine.applyInput(listOf(assignment(listOf("gate"), Value.Flag(true))))
        assertEquals(Value.Flag(true), engine.valueOf(listOf("active")))
        engine.applyInput(listOf(assignment(listOf("gate"), Value.Flag(false))))
        assertEquals(Value.Flag(false), engine.valueOf(listOf("active")))
    }

    @Test
    fun `says whether a derived field was overridden`() {
        val source = """
            form demo version = "1.0" {
              field gross { type = number }
              field net { type = number, value = gross / 2, overridable = true }
              field overridden { type = boolean, value = isOverridden(["net"]) }
              output { gross: number, net: number }
            }
        """
        val engine = engineOf(source)
        assertEquals(Value.Flag(false), engine.valueOf(listOf("overridden")))
        engine.applyInput(listOf(assignment(listOf("net"), text("99"))))
        assertEquals(Value.Flag(true), engine.valueOf(listOf("overridden")))
        assertEquals("99", engine.output()?.get("net"))
    }

    @Test
    fun `a reader of an overridden field sees the override`() {
        val source = """
            form demo version = "1.0" {
              field gross { type = number }
              field net { type = number, value = gross / 2, overridable = true }
              field double { type = number, value = net * 2 }
              output { gross: number, net: number, double: number }
            }
        """
        val engine = engineOf(source)
        engine.applyInput(listOf(assignment(listOf("gross"), text("100"))))
        assertEquals("50", engine.output()?.get("net"))
        assertEquals("100", engine.output()?.get("double"))
        engine.applyInput(listOf(assignment(listOf("net"), text("99"))))
        assertEquals("99", engine.output()?.get("net"))
        assertEquals("198", engine.output()?.get("double"))
    }
}
