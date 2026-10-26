package io.trugraph.formscript.engine

/**
 * The validity of a field (Spec-5.2).
 *
 * Validity is never stored: it is derived from the field's applicability and from the
 * outcomes of its constraints, every time it is asked for.
 */
enum class Validity { VALID, INVALID, PENDING, NOT_APPLICABLE }

/** The outcome of one constraint (Spec-5.2). */
data class ConstraintOutcome(
    val passed: Boolean,
    val deferred: Boolean,
    /** The severity of the constraint that produced the outcome (Spec-10.18). */
    val severity: String = "error",
)

/** A constraint passed. */
val PASSED = ConstraintOutcome(true, false)

/** A constraint failed. */
val FAILED = ConstraintOutcome(false, false)

/** A constraint was deferred: it could not be judged (Spec-5.12, Spec-10.33). */
val DEFERRED = ConstraintOutcome(true, true)

/**
 * Derives a field's validity from its applicability, its content and its
 * constraint outcomes (Spec-5.2).
 */
fun deriveValidity(
    applicability: Applicability,
    content: Content,
    outcomes: List<ConstraintOutcome>,
): Validity {
    if (applicability == Applicability.INAPPLICABLE) return Validity.NOT_APPLICABLE
    // Spec-5.6: a field that holds no answer is invalid by type finding.
    if (content == Content.UNPARSED || content == Content.FAILED) return Validity.INVALID
    // Spec-5.11: a warning is guidance, and guidance does not invalidate a field.
    if (outcomes.any { !it.passed && it.severity == "error" }) return Validity.INVALID
    if (outcomes.any { it.deferred }) return Validity.PENDING
    return Validity.VALID
}

/** Whether a violation may be shown yet (Spec-5.7, Spec-10.4). */
fun mayShowViolation(touched: Boolean, content: Content): Boolean = touched || content == Content.FAILED

/** Whether a `required` constraint is satisfied (Spec-10.8). */
fun satisfiesRequired(content: Content): Boolean = content != Content.EMPTY
