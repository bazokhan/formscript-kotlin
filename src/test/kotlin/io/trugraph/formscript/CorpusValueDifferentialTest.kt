package io.trugraph.formscript

import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.EntityKind
import io.trugraph.formscript.engine.RepeatMutation
import io.trugraph.formscript.runtime.Value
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
    private val KNOWN_EMPTY_RUN = setOf(
    )

    private val KNOWN_FILLED_RUN = setOf(
        "enketo-collections",
        "enketo-exclude-non-relevant-cascade-across-repeats",
        "enketo-nested-repeat-count",
        "enketo-nested-repeat-v5",
        "enketo-nested-repeats-itemset",
        "enketo-nested-repeats-nasty",
        "enketo-nested_repeats_triple",
        "enketo-repeat-count-nested-2",
        "enketo-repeat-count-nested-3",
        "enketo-repeat-count-relative-nested",
        "enketo-va_who_v1_5_3",
        "r4-questionnaire-ussg-fht",
        "r5-questionnaire-child-rel-demo",
    )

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
        }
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
        }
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
        return "$id: in $run this runtime produces ${actualJson}, the first implementation $expectedJson$notes"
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
