package io.trugraph.formscript

import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.EngineOptions
import io.trugraph.formscript.engine.RepeatMutation
import io.trugraph.formscript.engine.SourceStatus
import io.trugraph.formscript.engine.serialisedValue
import io.trugraph.formscript.engine.snapshotValue
import io.trugraph.formscript.runtime.Value
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

/**
 * The oracle: the expected values read out of the specification.
 *
 * The corpus fixtures are the differential — they carry the first implementation's
 * answers. The oracle carries the specification's. A runtime that satisfies the oracle
 * satisfies the specification, and an implementation that is wrong in the same way as
 * the first one fails here.
 *
 * Spec-15.6 names the four surfaces two runtimes must agree on: the field values, the
 * validity states, the validation error codes, and the output documents. Every run
 * states all four, so a runtime that agrees on the output document alone has not been
 * checked.
 */
class OracleTest {

    /** The state of one field, on the three stored axes and the value read. */
    private data class FieldReading(
        val path: String,
        val content: String,
        val applicability: String,
        val touched: Boolean,
        val value: Any?,
    )

    @Test
    fun `every run of the oracle gives the four surfaces the specification gives`() {
        checkRuns(Fixtures.load().oracle, "oracle")
    }

    @Test
    fun `every scenario gives the four surfaces the first implementation gives`() {
        val documents = Fixtures.load().scenarios
        checkRuns(documents, "scenario")
        val codes = documents.flatMap { it.runs }.flatMap { it.codes }
        assertTrue(codes.any { it.endsWith(": warning") }, "no scenario reaches a warning that fails")
        assertTrue(documents.flatMap { it.runs }.any { it.sources.isNotEmpty() }, "no scenario resolves a source")
    }

    private fun checkRuns(documents: List<OracleDocument>, label: String) {
        val fixtures = Fixtures.load()
        assertTrue(documents.isNotEmpty(), "the fixture carries no $label documents")
        // Every run is evaluated at the instant the fixture names, so a value the
        // runtime computed can be pinned and the two runtimes cannot disagree
        // about it by being run at a different moment.
        val now = Instant.parse(fixtures.oracleNow)
        val failures = mutableListOf<String>()
        for (document in documents) {
            for (run in document.runs) {
                val engine = Engine(
                    FormScript.parse(document.source),
                    EngineOptions(
                        now = { now },
                        sourceStatus = { name -> run.sources[name]?.let { statusOf(it.status) } },
                        sourceValue = { name -> run.sources[name]?.value },
                    ),
                )
                for (repeat in run.repeats) {
                    repeat(repeat.count) { engine.mutateRepeat(repeat.path, RepeatMutation.Add) }
                }
                val assignments = run.assignments.map { assignment ->
                    Assignment(assignment.path, valueOf(assignment.value))
                }
                val result = engine.applyInput(assignments)

                // The field values: the three stored axes, and the value read (Spec-5.8).
                val actualFields = engine.exportSnapshot().fields.map { field ->
                    val address = engine.addressOf(field.path, field.index)
                    FieldReading(
                        path = address.joinToString("."),
                        content = field.content.name.lowercase(),
                        applicability = field.applicability.name.lowercase(),
                        touched = field.touched,
                        value = readValueOf(engine.valueAt(address)),
                    )
                }.sortedBy { it.path }
                val expectedFields = run.fields.map { field ->
                    FieldReading(
                        path = field.path,
                        content = field.content,
                        applicability = field.applicability,
                        touched = field.touched,
                        value = plainOf(field.value),
                    )
                }.sortedBy { it.path }
                if (actualFields != expectedFields) {
                    failures += "${document.id}: ${run.name} — ${run.rule}\n" +
                        "    the field values differ\n" +
                        "      this runtime gives ${describeFields(actualFields)}\n" +
                        "      the specification gives ${describeFields(expectedFields)}"
                }

                // The validity states: the form's judgement, and the fields behind it.
                val validity = engine.validity()
                val actualValidity = listOf(
                    validity.valid,
                    validity.submittable,
                    validity.firstFailing?.joinToString(".") ?: "",
                    validity.invalidFields.map { it.joinToString(".") },
                    validity.pendingFields.map { it.joinToString(".") },
                )
                val expectedValidity = listOf(
                    run.validity.valid,
                    run.validity.submittable,
                    run.validity.firstFailing ?: "",
                    run.validity.invalid,
                    run.validity.pending,
                )
                if (actualValidity != expectedValidity) {
                    failures += "${document.id}: ${run.name} — ${run.rule}\n" +
                        "    the validity states differ\n" +
                        "      this runtime gives $actualValidity\n" +
                        "      the specification gives $expectedValidity"
                }

                // The validation error codes: what failed, what was deferred, and how
                // severe each of them is (Spec-10.18).
                val actualCodes = validity.violations.map {
                    "${it.path.joinToString(".")}: ${it.code}: ${it.severity}"
                }
                if (actualCodes != run.codes) {
                    failures += "${document.id}: ${run.name} — ${run.rule}\n" +
                        "    the error codes differ\n" +
                        "      this runtime gives $actualCodes\n" +
                        "      the specification gives ${run.codes}"
                }
                val actualDeferred = validity.deferred.map {
                    "${it.path.joinToString(".")}: ${it.code}: ${it.severity}"
                }
                if (actualDeferred != run.deferred) {
                    failures += "${document.id}: ${run.name} — ${run.rule}\n" +
                        "    the deferred constraints differ\n" +
                        "      this runtime gives $actualDeferred\n" +
                        "      the specification gives ${run.deferred}"
                }

                // The diagnostics the transaction reports.
                val actualDiagnostics = result.diagnostics.map { it.code }
                if (actualDiagnostics != run.diagnostics) {
                    failures += "${document.id}: ${run.name} — ${run.rule}\n" +
                        "    the diagnostics differ\n" +
                        "      this runtime gives $actualDiagnostics\n" +
                        "      the specification gives ${run.diagnostics}"
                }

                // The output document.
                val expected = run.output?.let { plainOf(it) }
                val actual = engine.output()
                if (actual != expected) {
                    failures += "${document.id}: ${run.name} — ${run.rule}\n" +
                        "    this runtime gives ${describe(actual)}, the specification gives ${describe(expected)}"
                }
            }
        }
        failures.forEach { println("ORACLE $it") }
        assertTrue(failures.isEmpty(), "the $label is not satisfied:\n${failures.joinToString("\n")}")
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

    /** The status of a source, as the oracle names it (Spec-11.7). */
    private fun statusOf(status: String): SourceStatus = when (status) {
        "idle" -> SourceStatus.IDLE
        "pending" -> SourceStatus.PENDING
        "ready" -> SourceStatus.READY
        "error" -> SourceStatus.ERROR
        else -> error("the oracle names a source status that is not one: $status")
    }

    /**
     * The value an expression reads, in the vocabulary of the specification.
     *
     * The two absences are distinct values (Spec-5.22), so `null` and `inapplicable`
     * are told apart here, and the error value is told apart from both (Spec-5.8).
     */
    private fun readValueOf(value: Value): Any? = when (value) {
        Value.Unknown -> null
        Value.Inapplicable -> "inapplicable"
        Value.Failure -> "error"
        // The fixture states the value in the form a document carries it
        // (Spec-4.36), which is the serialised form, not the value a host reads
        // (FORM-70: a number is a number to a host and canonical text on the wire).
        else -> serialisedValue(snapshotValue(value))
    }

    /** The plain form of an expected value. */
    private fun plainOf(json: Json?): Any? = when (json) {
        null -> null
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

    /** The field readings in a short form. */
    private fun describeFields(fields: List<FieldReading>): String = fields.joinToString(", ", "[", "]") {
        "${it.path} ${it.content}/${it.applicability}/${if (it.touched) "touched" else "untouched"}=${describe(it.value)}"
    }
}
