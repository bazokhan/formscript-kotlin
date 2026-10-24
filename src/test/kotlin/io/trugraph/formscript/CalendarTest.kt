package io.trugraph.formscript

import io.trugraph.formscript.analysis.BuiltinContext
import io.trugraph.formscript.analysis.ConformanceHarness
import io.trugraph.formscript.analysis.Evaluator
import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.runtime.valuesEqual
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * The calendar builtins of Spec-5.38 and Spec-5.46.
 */
class CalendarTest {

    private fun evaluate(expression: String, now: String = "2026-06-14T00:00:00Z"): Value {
        val parsed = ConformanceHarness.probeExpression(ConformanceHarness.asDocument(expression))
        val evaluator = Evaluator(context = BuiltinContext(now = { Instant.parse(now) }))
        return evaluator.evaluate(parsed!!)
    }

    private fun assertValue(expected: Value, actual: Value, message: String = "") {
        assertTrue(valuesEqual(expected, actual), "$message expected $expected, got $actual")
    }

    @Test
    fun `the calendar builtins read a date`() {
        assertValue(Value.Whole(java.math.BigInteger.valueOf(2026)), evaluate("year(2026-06-14)"))
        assertValue(Value.Whole(java.math.BigInteger.valueOf(6)), evaluate("month(2026-06-14)"))
        assertValue(Value.Whole(java.math.BigInteger.valueOf(14)), evaluate("day(2026-06-14)"))
    }

    @Test
    fun `the day of the week is numbered from zero, Sunday first`() {
        assertValue(Value.Whole(java.math.BigInteger.ZERO), evaluate("weekday(2026-06-14)"))
        assertValue(Value.Whole(java.math.BigInteger.valueOf(1)), evaluate("weekday(2026-06-15)"))
        assertValue(Value.Whole(java.math.BigInteger.valueOf(6)), evaluate("weekday(2026-06-20)"))
    }

    @Test
    fun `a month clamps the day to the last valid day`() {
        assertValue(Value.Moment("2026-02-28"), evaluate("dateAdd(2026-01-31, 1, \"mo\")"))
        assertValue(Value.Moment("2025-02-28"), evaluate("dateAdd(2024-02-29, 1, \"y\")"))
    }

    @Test
    fun `a unit the calendar does not know is the error value`() {
        assertValue(Value.Failure, evaluate("dateAdd(2026-01-31, 1, \"day\")"))
        assertValue(Value.Failure, evaluate("dateDiff(2026-01-01, 2026-01-11, \"day\")"))
    }

    @Test
    fun `the difference counts whole units toward zero`() {
        assertValue(Value.Whole(java.math.BigInteger.valueOf(10)), evaluate("dateDiff(2026-01-01, 2026-01-11, \"d\")"))
        assertValue(Value.Whole(java.math.BigInteger.valueOf(-10)), evaluate("dateDiff(2026-01-11, 2026-01-01, \"d\")"))
    }

    @Test
    fun `the age counts whole calendar years`() {
        assertValue(Value.Whole(java.math.BigInteger.valueOf(25)), evaluate("age(2000-06-15)"))
        assertValue(Value.Whole(java.math.BigInteger.valueOf(26)), evaluate("age(2000-01-01)"))
    }

    @Test
    fun `a 29 February birthday reaches its anniversary on 1 March`() {
        assertValue(
            Value.Whole(java.math.BigInteger.valueOf(25)),
            evaluate("age(2000-02-29)", "2026-02-28T00:00:00Z"),
        )
        assertValue(
            Value.Whole(java.math.BigInteger.valueOf(26)),
            evaluate("age(2000-02-29)", "2026-03-01T00:00:00Z"),
        )
    }

    @Test
    fun `now and today read the clock of the transaction`() {
        assertValue(Value.Moment("2026-06-14T00:00:00Z", true), evaluate("now()"))
        assertValue(Value.Moment("2026-06-14"), evaluate("today()"))
    }

    @Test
    fun `a date before another date is before it`() {
        assertValue(Value.Flag(true), evaluate("isBefore(2026-01-01, 2026-01-02)"))
        assertValue(Value.Flag(false), evaluate("isBefore(2026-01-02, 2026-01-01)"))
        assertValue(Value.Flag(true), evaluate("isAfter(2026-01-02, 2026-01-01)"))
    }
}
