package io.trugraph.formscript

import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.RepeatMutation
import io.trugraph.formscript.runtime.Value
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * The oracle: the expected outputs read out of the specification.
 *
 * The corpus fixtures are the differential — they carry the first implementation's
 * answers. The oracle carries the specification's. A runtime that satisfies the oracle
 * satisfies the specification, and an implementation that is wrong in the same way as
 * the first one fails here.
 */
class OracleTest {

    @Test
    fun `every run of the oracle gives the output the specification gives`() {
        val documents = Fixtures.load().oracle
        assertTrue(documents.isNotEmpty(), "the fixture carries no oracle documents")
        val failures = mutableListOf<String>()
        for (document in documents) {
            for (run in document.runs) {
                val engine = Engine(FormScript.parse(document.source))
                for (repeat in run.repeats) {
                    repeat(repeat.count) { engine.mutateRepeat(repeat.path, RepeatMutation.Add) }
                }
                val assignments = run.assignments.map { assignment ->
                    Assignment(assignment.path, valueOf(assignment.value))
                }
                val result = engine.applyInput(assignments)
                val expected = run.output?.let { plainOf(it) }
                val actual = result.output
                if (actual != expected) {
                    failures += "${document.id}: ${run.name} — ${run.rule}\n" +
                        "    this runtime gives ${describe(actual)}, the specification gives ${describe(expected)}"
                }
            }
        }
        failures.forEach { println("ORACLE $it") }
        assertTrue(failures.isEmpty(), "the oracle is not satisfied:\n${failures.joinToString("\n")}")
    }

    @Test
    fun `the oracle is taken from the revision of the specification this runtime is pinned to`() {
        val fixtures = Fixtures.load()
        assertEquals(
            fixtures.manifest.specRevision,
            fixtures.oracleRevision,
            "the oracle was written against r${fixtures.oracleRevision}, and the fixtures are from " +
                "r${fixtures.manifest.specRevision}",
        )
        assertEquals(
            SpecPin.SPEC_REVISION,
            fixtures.manifest.specRevision,
            "the fixtures are from r${fixtures.manifest.specRevision}, and this runtime is pinned to " +
                "r${SpecPin.SPEC_REVISION}",
        )
    }

    /** The value an assignment of the oracle carries. */
    private fun valueOf(json: Json): Value = when (json) {
        is Json.Str -> Value.Text(json.value)
        is Json.Flag -> Value.Flag(json.value)
        is Json.Num -> Value.Fraction(BigDecimal(json.text))
        else -> error("the oracle assigns a value that is not a string, a boolean or a number")
    }

    /** The plain form of an expected output. */
    private fun plainOf(json: Json): Any? = when (json) {
        is Json.Str -> json.value
        is Json.Flag -> json.value
        is Json.Num -> BigDecimal(json.text)
        is Json.Null -> null
        is Json.Arr -> json.items.map { plainOf(it) }
        is Json.Obj -> json.entries.mapValues { plainOf(it.value) }
    }

    /** A value in a short form. */
    private fun describe(value: Any?): String = when (value) {
        null -> "no output document"
        is Map<*, *> -> value.entries.joinToString(", ", "{", "}") { "${it.key}: ${describe(it.value)}" }
        is List<*> -> value.joinToString(", ", "[", "]") { describe(it) }
        else -> value.toString()
    }
}
