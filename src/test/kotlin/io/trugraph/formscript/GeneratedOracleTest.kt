package io.trugraph.formscript

import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.EngineOptions
import io.trugraph.formscript.engine.snapshotValue
import io.trugraph.formscript.runtime.Value
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Paths
import java.time.Instant

/**
 * The generated cases, checked on the surfaces the fixture constrains.
 *
 * `fixtures/generated-oracle.json` is written by `npm run fixture:oracle` in the
 * TypeScript repository from the generator and the Dafny-verified core. It
 * constrains field values and the output document, and it lists validity, error
 * codes, diagnostics, content, applicability and touched as unconstrained, because
 * the core has no model of them.
 *
 * This test honours that split in both directions: it compares what the fixture
 * constrains and refuses to compare what it does not, so it cannot pass by
 * agreeing about a surface nobody derived. It also refuses a fixture that
 * constrains nothing, and refuses one that has grown an expectation the oracle did
 * not produce.
 *
 * This is not the corpus coverage: `OracleTest` runs 21 corpus documents against a
 * spec-derived oracle on all four surfaces. These are generated cases on two.
 */
class GeneratedOracleTest {

    private val fixture: Json.Obj by lazy {
        val path = Paths.get("fixtures", "generated-oracle.json")
        assertTrue(Files.exists(path), "the generated fixture is missing: run npm run fixture:oracle")
        JsonReader.parse(Files.readString(path)) as Json.Obj
    }

    @Test
    fun `the fixture constrains only what the oracle derives, and constrains something`() {
        val surfaces = (fixture.field("surfaces") as Json.Arr).items.map { (it as Json.Str).value }
        assertEquals(listOf("fieldValues", "output"), surfaces, "the fixture constrains a surface it should not")

        val unconstrained = (fixture.field("unconstrained") as Json.Arr).items.map { (it as Json.Str).value }
        assertTrue(
            unconstrained.containsAll(listOf("validity", "codes", "diagnostics", "content", "applicability", "touched")),
            "the fixture no longer names every surface the oracle cannot derive: $unconstrained",
        )

        val documents = (fixture.field("documents") as Json.Arr).items.map { it as Json.Obj }
        assertTrue(documents.isNotEmpty(), "the fixture carries no documents")

        for (document in documents) {
            val id = (document.field("id") as Json.Str).value
            val runs = (document.field("runs") as Json.Arr).items.map { it as Json.Obj }
            assertTrue(runs.isNotEmpty(), "$id carries no run")
            for (run in runs) {
                for (forbidden in listOf("validity", "codes", "diagnostics")) {
                    assertTrue(
                        run.entries[forbidden] == null,
                        "$id: the fixture constrains '$forbidden', which the oracle does not derive",
                    )
                }
                val output = run.field("output") as Json.Obj
                val fields = run.field("fields") as Json.Arr
                assertTrue(
                    output.entries.isNotEmpty() || fields.items.isNotEmpty(),
                    "$id: this case constrains nothing, so passing it proves nothing",
                )
            }
        }
    }

    @Test
    fun `every generated case is satisfied on the surfaces the fixture constrains`() {
        val now = Instant.parse((fixture.field("now") as Json.Str).value)
        val documents = (fixture.field("documents") as Json.Arr).items.map { it as Json.Obj }
        val failures = mutableListOf<String>()

        for (document in documents) {
            val id = (document.field("id") as Json.Str).value
            val source = (document.field("source") as Json.Str).value
            val parsed = FormScript.parse(source)
            for (run in (document.field("runs") as Json.Arr).items.map { it as Json.Obj }) {
                val engine = Engine(parsed, EngineOptions(now = { now }))
                val assignments = (run.field("assignments") as Json.Arr).items.map { entry ->
                    val obj = entry as Json.Obj
                    Assignment(
                        (obj.field("path") as Json.Arr).items.map { (it as Json.Str).value },
                        valueOf(obj.field("value")),
                    )
                }
                val result = engine.applyInput(assignments)
                if (!result.committed) {
                    failures += "$id: the transaction did not commit"
                    continue
                }

                // The field values, on the two surfaces the fixture constrains.
                for (entry in (run.field("fields") as Json.Arr).items) {
                    val field = entry as Json.Obj
                    val path = (field.field("path") as Json.Str).value
                    val expected = plainOf(field.field("value"))
                    val actual = readValueOf(engine.valueAt(path.split(".")))
                    if (!sameValue(actual, expected)) {
                        failures += "$id: $path — this runtime gives ${describeOne(actual)}, the oracle gives ${describeOne(expected)}"
                    }
                }

                // The output document.
                val expectedOutput = plainOf(run.field("output")) as Map<*, *>
                val actualOutput = engine.output()
                for ((key, expected) in expectedOutput) {
                    val actual = (actualOutput as Map<*, *>?)?.get(key)
                    if (!sameValue(actual, expected)) {
                        failures += "$id: output $key — this runtime gives ${describeOne(actual)}, the oracle gives ${describeOne(expected)}"
                    }
                }
            }
        }

        failures.forEach { println("GENERATED $it") }
        assertTrue(failures.isEmpty(), "the generated fixture is not satisfied:\n${failures.joinToString("\n")}")
    }

    private fun valueOf(json: Json?): Value = when (json) {
        is Json.Str -> Value.Text(json.value)
        is Json.Flag -> Value.Flag(json.value)
        is Json.Num -> Value.Fraction(BigDecimal(json.text))
        else -> error("the generated fixture assigns a value that is not a string, a boolean or a number")
    }

    private fun readValueOf(value: Value): Any? = when (value) {
        Value.Unknown -> null
        Value.Inapplicable -> "inapplicable"
        Value.Failure -> "error"
        else -> snapshotValue(value)
    }

    private fun plainOf(json: Json?): Any? = when (json) {
        null -> null
        is Json.Str -> json.value
        is Json.Flag -> json.value
        is Json.Num -> BigDecimal(json.text)
        is Json.Null -> null
        is Json.Arr -> json.items.map { plainOf(it) }
        is Json.Obj -> json.entries.mapValues { plainOf(it.value) }
    }

    /**
     * Numeric equality, not `equals`: `BigDecimal` compares scale too, so the
     * runtime's `30` and the fixture's `30` would be "different" while printing the
     * same. The oracle states values, not their written scale.
     */
    private fun asNumber(value: Any?): BigDecimal? = when (value) {
        is BigDecimal -> value
        is Double -> BigDecimal(value.toString())
        is Float -> BigDecimal(value.toString())
        is Long -> BigDecimal(value)
        is Int -> BigDecimal(value)
        else -> null
    }

    private fun sameValue(a: Any?, b: Any?): Boolean = when {
        asNumber(a) != null && asNumber(b) != null -> asNumber(a)!!.compareTo(asNumber(b)!!) == 0
        a is Map<*, *> && b is Map<*, *> ->
            a.keys == b.keys && a.keys.all { key -> sameValue(a[key], b[key]) }
        a is List<*> && b is List<*> ->
            a.size == b.size && a.indices.all { index -> sameValue(a[index], b[index]) }
        else -> a == b
    }

    private fun describeOne(value: Any?): String = when (value) {
        null -> "null"
        is BigDecimal -> value.toPlainString()
        else -> "${value::class.simpleName}:$value"
    }
}
