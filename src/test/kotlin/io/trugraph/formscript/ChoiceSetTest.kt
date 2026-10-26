package io.trugraph.formscript

import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.EngineOptions
import io.trugraph.formscript.engine.SourceStatus
import io.trugraph.formscript.runtime.Value
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The choice set of §4.26 and the status namespaces of §6.3.
 *
 * A field that names a source has no options of its own: its choice set is
 * whatever the source yields, and a value outside the enum of the field is an
 * error rather than a silently accepted answer.
 */
class ChoiceSetTest {

    private fun engineOf(source: String, options: EngineOptions = EngineOptions()): Engine =
        Engine(FormScript.parse(source), options)

    private val OPTIONS_FROM = """
        form demo version = "1.0" {
          field name { type = string }
          source countries {
            url = "https://api.example.com/c"
            type = array of object { value: string, label: string }
          }
          field country { type = string, optionsFrom = countries }
          output { name: string, country: string }
        }
    """

    private val COUNTRIES = Value.Items(
        listOf(
            Value.Record(
                mapOf("value" to Value.Text("GB"), "label" to Value.Text("United Kingdom")),
            ),
            Value.Record(mapOf("value" to Value.Text("FR"), "label" to Value.Text("France"))),
        ),
    )

    @Test
    fun `reads the declared options of a field`() {
        val engine = engineOf(
            """
            form demo version = "1.0" {
              field country { type = string, options = ["GB" = "United Kingdom", "FR" = "France"] }
              output { country: string }
            }
            """,
        )
        val set = engine.choiceSetOf(listOf("country"))
        assertEquals(listOf("GB", "FR"), set?.options?.map { it.key })
        assertEquals(listOf("United Kingdom", "France"), set?.options?.map { it.label })
        assertEquals(null, set?.source)
        assertFalse(set?.pending ?: true)
    }

    @Test
    fun `leaves the choice set of a field that declares neither empty`() {
        val engine = engineOf(
            """
            form demo version = "1.0" {
              field country { type = string }
              output { country: string }
            }
            """,
        )
        val set = engine.choiceSetOf(listOf("country"))
        assertEquals(emptyList<String>(), set?.options?.map { it.key })
        assertFalse(set?.pending ?: true)
    }

    @Test
    fun `materialises the options a source yields`() {
        val engine = engineOf(
            OPTIONS_FROM,
            EngineOptions(
                sourceValue = { name -> if (name == "countries") COUNTRIES else null },
                sourceStatus = { name -> if (name == "countries") SourceStatus.READY else null },
            ),
        )
        val set = engine.choiceSetOf(listOf("country"))
        assertEquals(listOf("GB", "FR"), set?.options?.map { it.key })
        assertEquals(listOf("United Kingdom", "France"), set?.options?.map { it.label })
        assertEquals("countries", set?.source)
        assertFalse(set?.pending ?: true)
    }

    @Test
    fun `leaves the choice set empty for a source that yields no values`() {
        val engine = engineOf(
            OPTIONS_FROM,
            EngineOptions(
                sourceValue = { name -> if (name == "countries") Value.Items(emptyList()) else null },
                sourceStatus = { name -> if (name == "countries") SourceStatus.READY else null },
            ),
        )
        val set = engine.choiceSetOf(listOf("country"))
        assertEquals(emptyList<String>(), set?.options?.map { it.key })
        assertFalse(set?.pending ?: true)
    }

    @Test
    fun `marks the choice set pending while the source has not resolved`() {
        val engine = engineOf(
            OPTIONS_FROM,
            EngineOptions(
                sourceValue = { null },
                sourceStatus = { name -> if (name == "countries") SourceStatus.PENDING else null },
            ),
        )
        val set = engine.choiceSetOf(listOf("country"))
        assertEquals(emptyList<String>(), set?.options?.map { it.key })
        assertTrue(set?.pending ?: false)
    }

    @Test
    fun `carries the failure of a source that failed`() {
        val engine = engineOf(
            OPTIONS_FROM,
            EngineOptions(
                sourceStatus = { name -> if (name == "countries") SourceStatus.ERROR else null },
            ),
        )
        val result = engine.applyInput(
            listOf(io.trugraph.formscript.engine.Assignment(listOf("name"), Value.Text("Ada"))),
        )
        assertEquals(listOf("E-IO-01"), result.diagnostics.map { it.code })
        assertTrue(result.committed)
    }

    @Test
    fun `carries no failure for a source that yielded no values`() {
        val engine = engineOf(
            OPTIONS_FROM,
            EngineOptions(
                sourceValue = { name -> if (name == "countries") Value.Items(emptyList()) else null },
                sourceStatus = { name -> if (name == "countries") SourceStatus.READY else null },
            ),
        )
        val result = engine.applyInput(
            listOf(io.trugraph.formscript.engine.Assignment(listOf("name"), Value.Text("Ada"))),
        )
        assertEquals(emptyList<String>(), result.diagnostics.map { it.code })
        assertTrue(result.committed)
    }

    @Test
    fun `the field of a failed source accepts any value of its type`() {
        val engine = engineOf(
            OPTIONS_FROM,
            EngineOptions(
                sourceStatus = { name -> if (name == "countries") SourceStatus.ERROR else null },
            ),
        )
        val result = engine.applyInput(
            listOf(io.trugraph.formscript.engine.Assignment(listOf("country"), Value.Text("ZZ"))),
        )
        assertEquals(emptyList<Any>(), result.violations)
    }

    @Test
    fun `reports a value outside the enum of the field as E-TYPE-04`() {
        val engine = engineOf(
            """
            form demo version = "1.0" {
              field name { type = string }
              source countries {
                url = "https://api.example.com/c"
                type = array of object { value: string, label: string }
              }
              field country { type = enum("GB" = "United Kingdom"), optionsFrom = countries }
              output { name: string, country: enum("GB" = "United Kingdom") }
            }
            """,
            EngineOptions(
                sourceValue = { name ->
                    if (name == "countries") {
                        Value.Items(
                            listOf(
                                Value.Record(
                                    mapOf("value" to Value.Text("GB"), "label" to Value.Text("United Kingdom")),
                                ),
                                Value.Record(mapOf("value" to Value.Text("ZZ"), "label" to Value.Text("Nowhere"))),
                            ),
                        )
                    } else {
                        null
                    }
                },
                sourceStatus = { name -> if (name == "countries") SourceStatus.READY else null },
            ),
        )
        val result = engine.applyInput(listOf(io.trugraph.formscript.engine.Assignment(listOf("name"), Value.Text("Ada"))))
        assertFalse(result.committed)
        assertEquals("E-TYPE-04", result.diagnostics.first().code)
    }

    @Test
    fun `reads the status of a source`() {
        val engine = engineOf(
            """
            form demo version = "1.0" {
              source countries {
                url = "https://api.example.com/c"
                type = array of object { value: string, label: string }
              }
              field country { type = string, optionsFrom = countries }
              field status { type = string, value = ${'$'}countries.status }
              output { country: string, status: string }
            }
            """,
            EngineOptions(sourceStatus = { name -> if (name == "countries") SourceStatus.READY else null }),
        )
        val result = engine.submit()
        assertEquals("ready", result.output?.get("status"))
    }

    @Test
    fun `a path other than status does not resolve`() {
        val engine = engineOf(
            """
            form demo version = "1.0" {
              source countries {
                url = "https://api.example.com/c"
                type = array of object { value: string, label: string }
              }
              field country { type = string, optionsFrom = countries }
              field value { type = string, value = ${'$'}countries.value }
              output { country: string, value: string }
            }
            """,
        )
        val result = engine.submit()
        assertEquals(null, result.output?.get("value"))
    }
}
