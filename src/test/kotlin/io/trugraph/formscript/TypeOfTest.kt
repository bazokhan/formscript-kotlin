package io.trugraph.formscript

import io.trugraph.formscript.analysis.ConformanceHarness
import io.trugraph.formscript.analysis.Evaluator
import io.trugraph.formscript.runtime.Value
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The type names `typeOf` returns, as Spec-6.56 states them. */
class TypeOfTest {

    private fun evaluate(expression: String, bindings: Map<String, Value> = emptyMap()): Value {
        val parsed = ConformanceHarness.probeExpression(ConformanceHarness.asDocument(expression))
        val evaluator = Evaluator(resolve = { path -> bindings[path.firstOrNull() ?: ""] ?: Value.Unknown })
        return evaluator.evaluate(parsed!!)
    }

    private fun assertName(expected: String, expression: String) {
        val actual = evaluate("typeOf($expression)")
        assertTrue(actual is Value.Text && actual.value == expected, "typeOf($expression) expected \"$expected\", got $actual")
    }

    @Test
    fun `a literal has the type its value has`() {
        assertName("string", "\"a\"")
        assertName("string", "2024-01-01")
        assertName("string", "2024-01-01T00:00:00Z")
        assertName("string", "30d")
        assertName("boolean", "true")
        assertName("array", "[1]")
        assertName("object", "{ a: 1 }")
    }

    @Test
    fun `a decimal is an integer when it has no fractional part`() {
        assertName("integer", "1")
        assertName("integer", "1.0")
        assertName("integer", "2.0 + 1")
        assertName("number", "1.5")
        assertName("number", "0.1")
    }

    @Test
    fun `only a computed moment is a date`() {
        assertName("date", "toDate(\"2024-01-01\")")
        assertName("date", "today()")
        assertName("date", "now()")
    }

    @Test
    fun `an absence is named and the error value propagates`() {
        assertName("null", "null")
        assertName("inapplicable", "inapplicable")
        assertTrue(evaluate("typeOf(1 / 0)") === Value.Failure)
    }
}
