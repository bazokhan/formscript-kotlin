package io.trugraph.formscript

import io.trugraph.formscript.analysis.BuiltinsImplementation
import io.trugraph.formscript.analysis.ConformanceHarness
import io.trugraph.formscript.analysis.Evaluator
import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.runtime.valuesEqual
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class EvaluatorTest {

    private fun evaluate(expression: String, bindings: Map<String, Value> = emptyMap()): Value {
        val parsed = ConformanceHarness.probeExpression(ConformanceHarness.asDocument(expression))
        val evaluator = Evaluator(resolve = { path -> bindings[path.firstOrNull() ?: ""] ?: Value.Unknown })
        return evaluator.evaluate(parsed!!)
    }

    private fun assertValue(expected: Value, actual: Value, message: String = "") {
        assertTrue(valuesEqual(expected, actual), "$message expected ${expected}, got $actual")
    }

    @Test
    fun `and is Kleene three-valued logic`() {
        assertValue(Value.Flag(false), evaluate("false and x", mapOf("x" to Value.Unknown)))
        assertValue(Value.Unknown, evaluate("x and y", mapOf("x" to Value.Unknown, "y" to Value.Unknown)))
        assertValue(Value.Flag(true), evaluate("true and true"))
        assertValue(Value.Flag(false), evaluate("false and true"))
    }

    @Test
    fun `or is Kleene three-valued logic`() {
        assertValue(Value.Flag(true), evaluate("true or x", mapOf("x" to Value.Unknown)))
        assertValue(Value.Unknown, evaluate("x or y", mapOf("x" to Value.Unknown, "y" to Value.Unknown)))
        assertValue(Value.Flag(false), evaluate("false or false"))
    }

    @Test
    fun `an absorbed error is reported as a warning`() {
        val parsed = ConformanceHarness.probeExpression(ConformanceHarness.asDocument("false and x"))
        val evaluator = Evaluator(resolve = { path -> if (path.firstOrNull() == "x") Value.Failure else Value.Unknown })
        val value = evaluator.evaluate(parsed!!)
        assertValue(Value.Flag(false), value)
        assertEquals(listOf("W-EVAL-01"), evaluator.diagnostics.map { it.code })
    }

    @Test
    fun `negation leaves an absence alone`() {        assertValue(Value.Unknown, evaluate("not x", mapOf("x" to Value.Unknown)))
        assertValue(Value.Inapplicable, evaluate("not x", mapOf("x" to Value.Inapplicable)))
        assertValue(Value.Failure, evaluate("not x", mapOf("x" to Value.Failure)))
        assertValue(Value.Flag(true), evaluate("not false"))
    }

    @Test
    fun `the error value propagates and the absence follows it`() {
        assertValue(Value.Failure, evaluate("1/0"))
        assertValue(Value.Failure, evaluate("1/0 + 1"))
        assertValue(Value.Failure, evaluate("x + 1", mapOf("x" to Value.Failure)))
        assertValue(Value.Inapplicable, evaluate("x + y", mapOf("x" to Value.Inapplicable, "y" to Value.Unknown)))
        assertValue(Value.Unknown, evaluate("x + 1", mapOf("x" to Value.Unknown)))
    }

    @Test
    fun `coalescing falls through an absence and an empty value but not a zero`() {
        assertValue(Value.Text("d"), evaluate("null ?? \"d\""))
        assertValue(Value.Text("d"), evaluate("\"\" ?? \"d\""))
        assertValue(Value.Whole(java.math.BigInteger.ZERO), evaluate("0 ?? \"d\""))
        assertValue(Value.Flag(false), evaluate("false ?? \"d\""))
        assertValue(Value.Failure, evaluate("x ?? \"d\"", mapOf("x" to Value.Failure)))
    }

    @Test
    fun `a ternary on an absent condition yields the absence`() {
        assertValue(Value.Unknown, evaluate("x ? 1 : 2", mapOf("x" to Value.Unknown)))
        assertValue(Value.Inapplicable, evaluate("x ? 1 : 2", mapOf("x" to Value.Inapplicable)))
        assertValue(Value.Failure, evaluate("x ? 1 : 2", mapOf("x" to Value.Failure)))
        assertValue(Value.Whole(java.math.BigInteger.ONE), evaluate("true ? 1 : 2"))
    }

    @Test
    fun `between is inclusive at both bounds`() {
        assertValue(Value.Flag(true), evaluate("x is between 18 and 75", mapOf("x" to Value.Whole(java.math.BigInteger.valueOf(18)))))
        assertValue(Value.Flag(true), evaluate("x is between 18 and 75", mapOf("x" to Value.Whole(java.math.BigInteger.valueOf(75)))))
        assertValue(Value.Flag(false), evaluate("x is between 18 and 75", mapOf("x" to Value.Whole(java.math.BigInteger.valueOf(80)))))
        assertValue(Value.Unknown, evaluate("x is between 18 and 75", mapOf("x" to Value.Unknown)))
    }

    @Test
    fun `an empty collection gives the identity of its aggregate`() {
        assertValue(Value.Whole(java.math.BigInteger.ZERO), evaluate("sum(i in [], i.x)"))
        assertValue(Value.Whole(java.math.BigInteger.ZERO), evaluate("count(filter(i in [], i))"))
        assertValue(Value.Flag(false), evaluate("any(i in [], true)"))
        assertValue(Value.Flag(true), evaluate("all(i in [], true)"))
        assertValue(Value.Items(emptyList()), evaluate("map(i in [], i)"))
    }

    @Test
    fun `a number has one canonical form`() {
        assertEquals("0", BuiltinsImplementation.canonicalDecimal(BigDecimal("0")))
        assertEquals("100", BuiltinsImplementation.canonicalDecimal(BigDecimal("100")))
        assertEquals("2", BuiltinsImplementation.canonicalDecimal(BigDecimal("2.0")))
        assertEquals("0.1", BuiltinsImplementation.canonicalDecimal(BigDecimal("0.1")))
        assertEquals("123.45", BuiltinsImplementation.canonicalDecimal(BigDecimal("123.45")))
        assertEquals("1E+21", BuiltinsImplementation.canonicalDecimal(BigDecimal("1E+21")))
        assertEquals("1E-7", BuiltinsImplementation.canonicalDecimal(BigDecimal("1E-7")))
    }

    @Test
    fun `an out-of-range index reads as null rather than failing`() {
        assertValue(Value.Unknown, evaluate("list[0]"))
    }
}
