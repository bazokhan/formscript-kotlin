package io.trugraph.formscript

import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.EntityKind
import io.trugraph.formscript.engine.RepeatMutation
import io.trugraph.formscript.engine.Validity
import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.validation.FormFieldValidation
import io.trugraph.formscript.validation.FormValidationResult
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/**
 * The corpus, run through this runtime and compared with the first implementation at
 * the level of values.
 *
 * The analyzer's verdict is one thing; the output document is another. The output
 * document is what a form *means*, so this is the comparison that says whether two
 * runtimes agree about the language.
 *
 * The corpus is run twice: once empty, and once with every field of every converted
 * form answered. The empty run says little on its own, because every field of a
 * converted form is empty and every output entry is null. The filled run is what
 * exercises the coercion, the applicability, the derived values and the repeats.
 */
class CorpusValueDifferentialTest {

    /**
     * The forms this runtime still reads differently from the first implementation.
     *
     * This is a work list, not a licence. A form that comes to agree leaves the
     * list, and the test fails when a form that is *not* on the list starts to
     * disagree, so a difference can never appear quietly.
     */
    private val KNOWN_EMPTY_RUN = emptySet<String>()

    private val KNOWN_FILLED_RUN = emptySet<String>()

    /**
     * The corpus carries the validity judgement of every document.
     *
     * Spec-15.6 asks two runtimes to agree on the validity states, so the
     * comparison is only worth anything if the fixture carries them — and if
     * they are not all the same, or the comparison would pass on nothing.
     */
    @Test
    fun `the corpus carries the validity judgement of every document`() {
        val documents = Fixtures.load().corpus
        assertTrue(documents.isNotEmpty(), "the fixture carries no corpus documents")
        val missing = documents.filter { it.validity == null || it.filled?.validity == null }
        assertTrue(
            missing.isEmpty(),
            "${missing.size} of ${documents.size} documents carry no validity judgement",
        )
        val states = documents.flatMap { document ->
            (document.validity?.fields.orEmpty() + document.filled?.validity?.fields.orEmpty())
                .map { it.validity }
        }.toSet()
        assertTrue(
            states.contains("not_applicable") || states.contains("invalid") || states.contains("pending"),
            "every judgement is valid, so the comparison would pass on nothing",
        )
    }

    @Test
    fun `every converted form produces the same output document as the first implementation`() {
        val documents = Fixtures.load().corpus
        assertTrue(documents.isNotEmpty(), "the fixture carries no corpus documents")
        val forms = Fixtures.load().corpusForms.associateBy { it.id }
        val failures = mutableMapOf<String, String>()
        for (document in documents) {
            val form = forms.getValue(document.id)
            val parsed = try {
                FormScript.parse(form.source)
            } catch (error: FormScriptException) {
                failures[document.id] = "this runtime cannot parse the form: ${error.code}"
                continue
            }
            val engine = Engine(parsed)
            val result = engine.applyInput(emptyList())
            val difference = compare(document.id, "the empty run", result.output, document.output, result.diagnostics)
            if (difference != null) failures[document.id] = difference
            val validity = compareValidity(document.id, "the empty run", engine, document.validity)
            if (validity != null) failures[document.id] = validity
        }
        failures.forEach { (id, difference) -> println("DIFF empty $difference") }
        assertNoNewDifferences("the empty run", failures.keys, KNOWN_EMPTY_RUN)
    }

    @Test
    fun `every converted form produces the same output document when every field is answered`() {
        val documents = Fixtures.load().corpus
        assertTrue(documents.isNotEmpty(), "the fixture carries no corpus documents")
        val forms = Fixtures.load().corpusForms.associateBy { it.id }
        val failures = mutableMapOf<String, String>()
        for (document in documents) {
            val filled = document.filled
            if (filled == null) {
                failures[document.id] = "the fixture carries no filled run"
                continue
            }
            val form = forms.getValue(document.id)
            val parsed = try {
                FormScript.parse(form.source)
            } catch (error: FormScriptException) {
                failures[document.id] = "this runtime cannot parse the form: ${error.code}"
                continue
            }
            val engine = Engine(parsed)

            // Two elements in every repeat, so the repeat machinery is exercised.
            for (entity in engine.model.entities) {
                if (entity.kind != EntityKind.REPEAT) continue
                engine.mutateRepeat(entity.path, RepeatMutation.Add)
                engine.mutateRepeat(entity.path, RepeatMutation.Add)
            }

            val assignments = filled.assignments.map { assignment ->
                Assignment(assignment.path, valueOf(assignment.value))
            }
            val result = engine.applyInput(assignments)
            val difference = compare(document.id, "the filled run", result.output, filled.output, result.diagnostics)
            if (difference != null) failures[document.id] = difference
            val validity = compareValidity(document.id, "the filled run", engine, filled.validity)
            if (validity != null) failures[document.id] = validity
        }
        failures.forEach { (id, difference) -> println("DIFF filled $difference") }
        assertNoNewDifferences("the filled run", failures.keys, KNOWN_FILLED_RUN)
    }

    /**
     * The differences must be exactly the known ones.
     *
     * A form that comes to agree leaves the list, and a form that starts to
     * disagree is a failure: the list is the work list, and it may only shrink.
     */
    private fun assertNoNewDifferences(run: String, differing: Set<String>, known: Set<String>) {
        val new = differing - known
        val fixed = known - differing
        assertTrue(
            new.isEmpty() && fixed.isEmpty(),
            "in $run ${new.size} forms disagree that did not before, and ${fixed.size} that " +
                "agreed before do not:\n" +
                "  new: ${new.sorted()}\n" +
                "  fixed: ${fixed.sorted()}",
        )
    }

    /** The value an assignment of the fixture carries. */
    private fun valueOf(json: Json): Value = when (json) {
        is Json.Str -> Value.Text(json.value)
        is Json.Flag -> Value.Flag(json.value)
        is Json.Num -> Value.Fraction(BigDecimal(json.text))
        else -> error("the fixture assigns a value that is not a string, a boolean or a number")
    }

    /** The name the specification gives a validity state (Spec-5.2). */
    private fun Validity.specName(): String = when (this) {
        Validity.VALID -> "valid"
        Validity.INVALID -> "invalid"
        Validity.PENDING -> "pending"
        Validity.NOT_APPLICABLE -> "not_applicable"
    }

    /**
     * The validity judgement of this runtime, compared with the first implementation's.
     *
     * Spec-15.6 asks two runtimes to agree on the validity states as well as on
     * the output document, so the states are compared field by field: which
     * field is valid, which is invalid, which is pending and which is not
     * applicable, and which constraint failed where one did.
     */
    private fun compareValidity(
        id: String,
        run: String,
        engine: Engine,
        expected: CorpusValidity?,
    ): String? {
        val theirs = expected ?: return null
        val judgement = engine.validity()
        val problems = mutableListOf<String>()

        if (judgement.valid != theirs.valid) {
            problems.add("the form is valid=${judgement.valid} here and valid=${theirs.valid} there")
        }
        if (judgement.submittable != theirs.submittable) {
            problems.add(
                "the form is submittable=${judgement.submittable} here and " +
                    "submittable=${theirs.submittable} there",
            )
        }
        if (judgement.firstFailing != theirs.firstFailing) {
            problems.add(
                "the first failing field is ${judgement.firstFailing} here and " +
                    "${theirs.firstFailing} there",
            )
        }

        val mine = engine.fieldValidities().associateBy { it.path }
        val there = theirs.fields.associateBy { it.path }
        for ((path, field) in there) {
            val other = mine[path]
            if (other == null) {
                problems.add("$path has no judgement here")
                continue
            }
            val name = other.result.validity.specName()
            if (name != field.validity) {
                problems.add("$path is $name here and ${field.validity} there")
            }
            val codes = other.result.violations.map { it.code }.sorted()
            val expectedCodes = field.violations.map { it.code }.sorted()
            if (codes != expectedCodes) {
                problems.add("$path reports $codes here and $expectedCodes there")
            }
            // The severity of a violation is part of what a runtime reports: a
            // warning is guidance and an error stops the form (Spec-10.18).
            val severities = other.result.violations.map { "${it.code}: ${it.severity}" }.sorted()
            val expectedSeverities = field.violations.map { "${it.code}: ${it.severity}" }.sorted()
            if (severities != expectedSeverities) {
                problems.add("$path reports $severities here and $expectedSeverities there")
            }
        }
        for (path in mine.keys) {
            if (path !in there) problems.add("$path has a judgement here and none there")
        }

        return if (problems.isEmpty()) {
            null
        } else {
            "$id: in $run ${problems.size} validity differences: ${problems.joinToString("; ")}"
        }
    }

    /** Compares an output document with the one the first implementation produced. */
    private fun compare(
        id: String,
        run: String,
        actual: Map<String, Any?>?,
        expected: Map<String, Json>?,
        diagnostics: List<io.trugraph.formscript.analysis.Diagnostic>,
    ): String? {
        if (actual == null && expected == null) return null
        val notes = if (diagnostics.isEmpty()) "" else " [${diagnostics.joinToString(", ")}]"
        if (actual == null || expected == null) {
            return "$id: in $run this runtime produces ${describe(actual)}, the first implementation " +
                "${describe(expected)}$notes"
        }
        val actualJson = Json.Obj(actual.entries.associate { (key, value) -> key to jsonOf(value) })
        val expectedJson = Json.Obj(expected)
        if (actualJson == expectedJson) return null
        val differences = differences(actualJson, expectedJson)
        val shown = differences.joinToString("; ") { (path, mine, theirs) ->
            "$path: this runtime has ${mine.toText()}, the first implementation ${theirs.toText()}"
        }
        return "$id: in $run ${differences.size} entries differ: $shown$notes"
    }

    /**
     * The leaves at which two output documents differ, and the values they hold there.
     *
     * The comparison is by path, and it walks into arrays and objects, so a difference
     * is reported as a difference of one leaf rather than as two documents.
     */
    private fun differences(actual: Json, expected: Json, path: String = ""): List<Triple<String, Json, Json>> {
        if (actual == expected) return emptyList()
        if (actual is Json.Arr && expected is Json.Arr) {
            val found = mutableListOf<Triple<String, Json, Json>>()
            for (index in 0 until maxOf(actual.items.size, expected.items.size)) {
                val mine = actual.items.getOrNull(index) ?: Json.Null
                val theirs = expected.items.getOrNull(index) ?: Json.Null
                found += differences(mine, theirs, "$path[$index]")
            }
            return found
        }
        if (actual is Json.Obj && expected is Json.Obj) {
            val found = mutableListOf<Triple<String, Json, Json>>()
            for (key in (actual.entries.keys + expected.entries.keys).sorted()) {
                val mine = actual.entries[key]
                val theirs = expected.entries[key]
                if (mine == null || theirs == null) {
                    found += Triple(
                        if (path.isEmpty()) key else "$path.$key",
                        mine ?: Json.Null,
                        theirs ?: Json.Null,
                    )
                    continue
                }
                found += differences(mine, theirs, if (path.isEmpty()) key else "$path.$key")
            }
            return found
        }
        return listOf(Triple(path.ifEmpty { "<document>" }, actual, expected))
    }

    /** The value in a short form. */
    private fun Json.toText(): String = when (this) {
        is Json.Null -> "null"
        is Json.Str -> "\"$value\""
        is Json.Flag -> value.toString()
        is Json.Num -> text
        is Json.Arr -> "[${items.size} items]"
        is Json.Obj -> "{${entries.size} entries}"
    }

    private fun describe(output: Map<String, Any?>?): String =
        if (output == null) "no output document" else "an output document"

    /** The JSON form of a value of the output document. */
    private fun jsonOf(value: Any?): Json = when (value) {
        null -> Json.Null
        is String -> Json.Str(value)
        is Boolean -> Json.Flag(value)
        is List<*> -> Json.Arr(value.map { jsonOf(it) })
        is Map<*, *> -> Json.Obj(value.entries.associate { (key, item) -> key.toString() to jsonOf(item) })
        else -> error("the output document holds a value this runtime cannot put in JSON: $value")
    }
}
