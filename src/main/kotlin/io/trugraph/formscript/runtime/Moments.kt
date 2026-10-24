package io.trugraph.formscript.runtime

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * The instant a moment denotes (Spec-5.38).
 *
 * A date is midnight UTC on that day, and a datetime without an offset is read as
 * UTC as well. The text of a moment is the source form; the instant is what it
 * means.
 */
private val DATE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

private val DATETIME =
    Regex("^(\\d{4}-\\d{2}-\\d{2})T(\\d{2}:\\d{2}:\\d{2})(?:\\.(\\d{1,3}))?(Z|[+-]\\d{2}:\\d{2})?$")

/** The instant the text of a moment denotes, or null when it is not a moment. */
fun instantOfMoment(text: String): Instant? {
    val date = DATE.matchEntire(text)
    if (date != null) {
        return try {
            LocalDate.of(
                date.groupValues[1].toInt(),
                date.groupValues[2].toInt(),
                date.groupValues[3].toInt(),
            ).atStartOfDay(ZoneOffset.UTC).toInstant()
        } catch (error: java.time.DateTimeException) {
            null
        }
    }
    val moment = DATETIME.matchEntire(text) ?: return null
    val offset = when (val suffix = moment.groupValues[4]) {
        "", "Z" -> ZoneOffset.UTC
        else -> ZoneOffset.of(suffix)
    }
    val fraction = moment.groupValues[3].padEnd(3, '0')
    return try {
        LocalDateTime.parse("${moment.groupValues[1]}T${moment.groupValues[2]}.$fraction").toInstant(offset)
    } catch (error: java.time.DateTimeException) {
        null
    }
}
