package io.trugraph.formscript.analysis

import io.trugraph.formscript.FormScript
import io.trugraph.formscript.ast.Attribute
import io.trugraph.formscript.ast.BinaryExpression
import io.trugraph.formscript.ast.BlockDefinition
import io.trugraph.formscript.ast.BlockKind
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.ReferenceExpression
import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.runtime.describeValue
import io.trugraph.formscript.runtime.isError
import io.trugraph.formscript.runtime.valuesEqual
import java.math.BigDecimal

/** What one §18.3 row produced, and whether it held. */
data class RowOutcome(
    val passed: Boolean,
    val expected: String,
    val actual: String,
)

/**
 * The harness for the §18.3 rows.
 *
 * The rows are the specification's own, so the harness is written to the
 * specification: an expression is wrapped in a document, the document is parsed, and
 * the row is judged by what the runtime does with it.
 */
object ConformanceHarness {

    /** Wraps an expression so that it can be parsed as a document. */
    fun asDocument(expression: String): String =
        "form a version = \"1.0\" { field probe { type = any, value = $expression } }"

    /** The expression of the probe field of a wrapped document. */
    fun probeExpression(source: String): Expression? {
        val document = FormScript.parse(source)
        for (statement in document.form.body.statements) {
            if (statement !is BlockDefinition || statement.kind != BlockKind.FIELD) continue
            for (inner in statement.body.statements) {
                if (inner is Attribute && inner.name == "value") return inner.value
            }
        }
        return null
    }

    /** The value a §18.3 literal denotes. */
    fun literalValue(literal: String): Value = when {
        literal == "true" -> Value.Flag(true)
        literal == "false" -> Value.Flag(false)
        literal == "null" -> Value.Unknown
        literal == "inapplicable" -> Value.Inapplicable
        literal == "[]" -> Value.Items(emptyList())
        literal.startsWith("\"") && literal.endsWith("\"") && literal.length >= 2 ->
            Value.Text(literal.substring(1, literal.length - 1))
        literal.matches(NUMBER) -> Value.Fraction(BigDecimal(literal))
        else -> Value.Text(literal)
    }

    /** The value a binding denotes. */
    fun bindingValue(value: String): Value = when (value) {
        "null" -> Value.Unknown
        "inapplicable" -> Value.Inapplicable
        else -> literalValue(value)
    }

    /** Runs one §18.3 row. */
    fun run(row: io.trugraph.formscript.EvaluationRow): RowOutcome {
        val source = asDocument(row.expression)

        if (row.expected is io.trugraph.formscript.Expected.CompileError) {
            val analyzer = DocumentAnalyzer()
            val document = FormScript.parse(source)
            val diagnostics = analyzer.analyze(document)
            val first = diagnostics.firstOrNull { it.severity == "error" }
            return RowOutcome(
                passed = first?.code == row.expected.code,
                expected = row.expected.code,
                actual = first?.code ?: "(no diagnostics)",
            )
        }

        val expression = probeExpression(source)
            ?: return RowOutcome(false, "an expression", "(no expression)")

        if (row.expected is io.trugraph.formscript.Expected.Note) {
            val ok = expression is BinaryExpression &&
                expression.operator == "-" &&
                expression.left is ReferenceExpression
            return RowOutcome(
                passed = ok,
                expected = row.expected.text,
                actual = if (ok) "a subtraction" else "not a subtraction",
            )
        }

        val bindings = row.bindings.associateTo(mutableMapOf()) { it.name to bindingValue(it.value) }
        if (row.emptyCollection) {
            val indexed = (expression as? io.trugraph.formscript.ast.IndexExpression)?.target
            val name = (indexed as? ReferenceExpression)?.path?.firstOrNull()
            if (name != null) bindings[name] = Value.Items(emptyList())
        }

        val evaluator = Evaluator(
            resolve = { path -> bindings[path.firstOrNull() ?: ""] ?: Value.Unknown },
            position = { row.position },
        )
        val actual = evaluator.evaluate(expression)

        if (row.expected is io.trugraph.formscript.Expected.ErrorValue) {
            return RowOutcome(
                passed = isError(actual),
                expected = "the error value",
                actual = if (isError(actual)) "the error value" else describeValue(actual),
            )
        }

        val expected = row.expected as io.trugraph.formscript.Expected.Value
        if (!valuesEqual(actual, literalValue(expected.literal))) {
            return RowOutcome(false, expected.literal, describeValue(actual))
        }

        val resultType = expected.resultType
        if (resultType != null) {
            val inferred = TypeChecker().typeOf(expression).name.name.lowercase()
            if (inferred != resultType) {
                return RowOutcome(false, "$resultType arithmetic", "$inferred arithmetic")
            }
        }

        return RowOutcome(true, expected.literal, describeValue(actual))
    }

    private val NUMBER = Regex("^-?\\d+(\\.\\d+)?$")
}
