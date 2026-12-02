package io.trugraph.formscript.analysis

import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.runtime.instantOfMoment
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The calendar of Spec-5.38 and Spec-5.46.
 *
 * A date or a datetime is an instant in UTC: a date is midnight UTC on that day, and
 * a datetime without an offset is read as UTC as well.
 */
object Calendar {

    /** The units of Spec-5.38: the duration-literal suffixes of §3.6. */
    val UNITS = listOf("s", "m", "h", "d", "w", "mo", "y")

    /** The instant a moment denotes, or null when the text is not a moment. */
    fun instant(text: String): Instant? = instantOfMoment(text)

    /** The instant a value denotes, when it is a date or a datetime. */
    fun instantOf(value: Value): Instant? = when (value) {
        is Value.Moment -> instant(value.text)
        is Value.Text -> instant(value.value)
        else -> null
    }

    /** The canonical text of an instant: a date, or a datetime in UTC. */
    fun textOf(instant: Instant, datetime: Boolean): String = if (datetime) {
        instantText(instant)
    } else {
        DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC).format(instant)
    }

    /**
     * The wire form of a moment: RFC 3339 in UTC, with exactly three fractional
     * digits (Spec-4.46).
     */
    fun instantText(instant: Instant): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(instant)

    /**
     * An instant moved by an amount of a unit (Spec-5.38).
     *
     * Months and years are added first and the day is clamped to the last valid day,
     * so `dateAdd(2026-01-31, 1, "mo")` is `2026-02-28`. An unknown unit is null.
     */
    fun add(base: Instant, amount: Long, unit: String): Instant? {
        val moment = base.atZone(ZoneOffset.UTC)
        val moved = when (unit) {
            "y" -> moment.plusYears(amount)
            "mo" -> moment.plusMonths(amount)
            "w" -> moment.plusWeeks(amount)
            "d" -> moment.plusDays(amount)
            "h" -> moment.plusHours(amount)
            "m" -> moment.plusMinutes(amount)
            "s" -> moment.plusSeconds(amount)
            else -> return null
        }
        return moved.toInstant()
    }

    /**
     * The whole units from one instant to another (Spec-5.38), truncated toward
     * zero. An unknown unit is null.
     */
    fun difference(from: Instant, to: Instant, unit: String): Long? = when (unit) {
        "y", "mo" -> wholeCalendarUnits(from, to, unit)
        "w" -> truncate(to.toEpochMilli() - from.toEpochMilli(), 7L * 86_400_000L)
        "d" -> truncate(to.toEpochMilli() - from.toEpochMilli(), 86_400_000L)
        "h" -> truncate(to.toEpochMilli() - from.toEpochMilli(), 3_600_000L)
        "m" -> truncate(to.toEpochMilli() - from.toEpochMilli(), 60_000L)
        "s" -> truncate(to.toEpochMilli() - from.toEpochMilli(), 1_000L)
        else -> null
    }

    /** The number of whole units, truncated toward zero (Spec-5.38); integer division already truncates. */
    private fun truncate(millis: Long, unit: Long): Long = millis / unit

    /**
     * The whole months or years from one instant to another (Spec-5.38): `n` fit when
     * adding `n` of them to `from`, with the day clamped, does not pass `to`.
     * Subtracting the calendar fields would count 31 January to 1 March as two months.
     */
    private fun wholeCalendarUnits(from: Instant, to: Instant, unit: String): Long {
        val left = from.atZone(ZoneOffset.UTC)
        val right = to.atZone(ZoneOffset.UTC)
        val direction = if (to >= from) 1 else -1
        val months = (right.year - left.year) * 12L + (right.monthValue - left.monthValue).toLong()
        var count = if (unit == "y") months / 12L else months
        fun fits(n: Long): Boolean {
            val moved = add(from, n, unit) ?: return false
            return moved.compareTo(to) * direction <= 0
        }
        while (count != 0L && !fits(count)) count -= direction
        while (fits(count + direction)) count += direction
        return count
    }

    /**
     * The age in whole calendar years (Spec-5.46).
     *
     * The anniversary is the birth month and day in the current year, except that a
     * 29 February birth date reaches its anniversary on 1 March in a non-leap year
     * (Spec-5.38).
     */
    fun ageInYears(birth: Instant, today: Instant): Int {
        val born = birth.atZone(ZoneOffset.UTC).toLocalDate()
        val day = today.atZone(ZoneOffset.UTC).toLocalDate()
        val years = day.year - born.year
        if (years < 0) return years
        val anniversary = if (born.monthValue == 2 && born.dayOfMonth == 29 && !day.isLeapYear) {
            LocalDate.of(day.year, 3, 1)
        } else {
            LocalDate.of(day.year, born.monthValue, born.dayOfMonth)
        }
        return if (anniversary.isAfter(day)) years - 1 else years
    }
}
