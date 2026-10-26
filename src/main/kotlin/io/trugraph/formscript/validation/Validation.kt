package io.trugraph.formscript.validation

import io.trugraph.formscript.analysis.PatternDialect
import io.trugraph.formscript.ast.Constraint
import io.trugraph.formscript.ast.CrossConstraint
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.ListConstraint
import io.trugraph.formscript.ast.PathConstraint
import io.trugraph.formscript.ast.SimpleConstraint
import io.trugraph.formscript.ast.Validation
import io.trugraph.formscript.ast.ValueConstraint
import io.trugraph.formscript.engine.Applicability
import io.trugraph.formscript.engine.ConstraintOutcome
import io.trugraph.formscript.engine.Content
import io.trugraph.formscript.engine.DEFERRED
import io.trugraph.formscript.engine.FAILED
import io.trugraph.formscript.engine.PASSED
import io.trugraph.formscript.engine.Validity
import io.trugraph.formscript.engine.deriveValidity
import io.trugraph.formscript.engine.mayShowViolation
import io.trugraph.formscript.engine.satisfiesRequired
import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.runtime.instantOfMoment
import io.trugraph.formscript.runtime.isAbsent
import io.trugraph.formscript.runtime.isError
import io.trugraph.formscript.runtime.numericValue
import io.trugraph.formscript.runtime.valuesEqual
import java.math.BigDecimal

/**
 * A message that failed a constraint (Spec-10.5), or a type finding (Spec-5.6).
 *
 * The message key names the entry of the catalogue, so that the message can be
 * localised (Spec-10.10, Spec-12.7).
 */
data class Violation(
    val code: String,
    val severity: String,
    val message: String,
    val messageKey: String,
    val kind: String,
    val path: List<String>,
)

/** The context a constraint is evaluated in. */
data class ConstraintContext(val path: List<String>, val value: Value)

/** What a runtime supplies to the validator. */
interface ValidationEnvironment {
    /** Evaluates an expression; `self` is bound to the context's value. */
    fun evaluate(expression: Expression, context: ConstraintContext): Value

    /** Reads another field's value (Spec-10.12). */
    fun read(path: List<String>): Value

    /** The values of the other fields at a path, for `unique`. */
    fun peers(path: List<String>): List<Value>
}

/** What the validator needs to know about one field. */
data class FieldValidationInput(
    val path: List<String>,
    val content: Content,
    val touched: Boolean,
    val applicability: Applicability,
    /** The value the field holds, as an expression sees it. */
    val value: Value,
    val constraints: List<Validation>,
    /** The keys the field's choice set permits (Spec-10.30); empty when it has none. */
    val choiceSet: List<String> = emptyList(),
)

/** The judgement of one field. */
data class FieldValidationResult(
    val validity: Validity,
    /** Every binding constraint that failed, not just the first (Spec-10.5). */
    val violations: List<Violation>,
    /** The constraints that could not be judged (Spec-5.12, Spec-10.33). */
    val deferred: List<Violation>,
    /** Whether a violation may be shown yet (Spec-10.4). */
    val mayShow: Boolean,
    /** An error value reached a constraint; the transaction must abort (Spec-6.3). */
    val error: Boolean,
)

/** What a guard says about a constraint. */
private enum class GuardOutcome { BINDS, SKIPPED, DEFERRED, ERROR }

/** What a constraint says about the field. */
private sealed interface CheckOutcome {
    data object Pass : CheckOutcome
    data object Deferred : CheckOutcome
    data object Error : CheckOutcome
    data class Fail(val code: String, val message: String, val messageKey: String) : CheckOutcome
}

/** The guard of a constraint, when it has one. */
private fun guardOf(constraint: Constraint): Expression? = when (constraint) {
    is SimpleConstraint -> constraint.guard
    is ValueConstraint -> constraint.guard
    is ListConstraint -> constraint.guard
    is PathConstraint -> constraint.guard
    is CrossConstraint -> constraint.guard
}

/** The name of a constraint, for the violation's kind. */
private fun Constraint.name(): String = when (this) {
    is SimpleConstraint -> name
    is ValueConstraint -> name
    is ListConstraint -> name
    is PathConstraint -> name
    is CrossConstraint -> "cross"
}

/**
 * Judges one field's constraints; every binding failure is reported (Spec-10.5).
 */
fun evaluateField(
    input: FieldValidationInput,
    environment: ValidationEnvironment,
): FieldValidationResult {
    if (input.applicability == Applicability.INAPPLICABLE) {
        return FieldValidationResult(
            validity = Validity.NOT_APPLICABLE,
            violations = emptyList(),
            deferred = emptyList(),
            mayShow = false,
            error = false,
        )
    }

    // Spec-5.6: a field whose content is `unparsed` or `failed` holds no answer.
    // There is nothing for a constraint to test, and the field is invalid by type
    // finding — the finding is what is reported against it.
    if (input.content == Content.UNPARSED || input.content == Content.FAILED) {
        return FieldValidationResult(
            validity = Validity.INVALID,
            violations = listOf(typeFinding(input)),
            deferred = emptyList(),
            mayShow = mayShowViolation(input.touched, input.content),
            error = false,
        )
    }

    val context = ConstraintContext(input.path, input.value)
    val outcomes = mutableListOf<ConstraintOutcome>()
    val violations = mutableListOf<Violation>()
    val deferred = mutableListOf<Violation>()
    var error = false

    // Spec-10.30: the choice set constrains the value. Spec-10.32: it is
    // vacuous over a field that holds nothing.
    if (input.choiceSet.isNotEmpty() && !isVacuous(input)) {
        val permitted = input.value is Value.Text && input.choiceSet.contains(input.value.value)
        if (permitted) {
            outcomes += PASSED
        } else {
            outcomes += FAILED
            violations += choiceSetFinding(input)
        }
    }

    for (spec in input.constraints) {
        val guard = guardOf(spec.constraint)
        val guardOutcome = if (guard == null) {
            GuardOutcome.BINDS
        } else {
            when (val value = environment.evaluate(guard, context)) {
                is Value.Flag -> if (value.value) GuardOutcome.BINDS else GuardOutcome.SKIPPED
                else -> if (isError(value)) GuardOutcome.ERROR else GuardOutcome.DEFERRED
            }
        }

        if (guardOutcome == GuardOutcome.SKIPPED) continue

        if (guardOutcome == GuardOutcome.DEFERRED) {
            outcomes += DEFERRED.copy(severity = spec.severity)
            deferred += deferredViolation(spec, input.path)
            continue
        }

        if (guardOutcome == GuardOutcome.ERROR) {
            error = true
            outcomes += FAILED.copy(severity = spec.severity)
            continue
        }

        when (val outcome = checkConstraint(spec, input, context, environment)) {
            is CheckOutcome.Error -> {
                error = true
                outcomes += FAILED.copy(severity = spec.severity)
            }
            is CheckOutcome.Deferred -> {
                outcomes += DEFERRED.copy(severity = spec.severity)
                deferred += deferredViolation(spec, input.path)
            }
            is CheckOutcome.Fail -> {
                outcomes += FAILED.copy(severity = spec.severity)
                violations += Violation(
                    code = outcome.code,
                    severity = spec.severity,
                    message = outcome.message,
                    messageKey = outcome.messageKey,
                    kind = spec.constraint.name(),
                    path = input.path,
                )
            }
            is CheckOutcome.Pass -> outcomes += PASSED.copy(severity = spec.severity)
        }
    }

    return FieldValidationResult(
        validity = deriveValidity(input.applicability, input.content, outcomes),
        violations = violations,
        deferred = deferred,
        mayShow = mayShowViolation(input.touched, input.content),
        error = error,
    )
}

/** The violation a deferred constraint reports (Spec-5.12, Spec-10.5). */
private fun deferredViolation(spec: Validation, path: List<String>): Violation = Violation(
    code = "E-VAL-05",
    severity = spec.severity,
    message = "constraint deferred: it could not be judged",
    messageKey = "validation.constraint.deferred",
    kind = spec.constraint.name(),
    path = path,
)

/** The type finding of Spec-5.6: the value does not fit the field's declared type. */
private fun typeFinding(input: FieldValidationInput): Violation = Violation(
    code = "E-EVAL-05",
    severity = "error",
    message = "the value does not fit the declared type",
    messageKey = "validation.type",
    kind = "type",
    path = input.path,
)

/** The choice set of Spec-10.30: the value is not among the field's options. */
private fun choiceSetFinding(input: FieldValidationInput): Violation = Violation(
    code = "E-VAL-02",
    severity = "error",
    message = "the value is not one of the options",
    messageKey = "validation.choice",
    kind = "membership",
    path = input.path,
)

/** Judges one constraint of a field. */
private fun checkConstraint(
    spec: Validation,
    input: FieldValidationInput,
    context: ConstraintContext,
    environment: ValidationEnvironment,
): CheckOutcome {
    val constraint = spec.constraint
    return when (constraint) {
        is SimpleConstraint -> when (constraint.name) {
            "required" -> checkRequired(input)
            "accepted" -> checkAccepted(input)
            "email", "phone", "url" -> checkFormat(constraint.name, input)
            else -> CheckOutcome.Pass
        }
        is ValueConstraint -> when (constraint.name) {
            "min", "max" -> checkNumeric(constraint.name, constraint.value, input, context, environment)
            "minLength", "maxLength" -> checkLength(constraint.name, constraint.value, input, context, environment)
            "pattern" -> checkPattern(constraint.value, input, context, environment)
            "multipleOf" -> checkMultipleOf(constraint.value, input, context, environment)
            "custom" -> checkCustom(constraint.value, context, environment)
            else -> CheckOutcome.Pass
        }
        is ListConstraint -> when (constraint.name) {
            "in", "notIn" -> checkMembership(constraint.name, constraint.values, input, context, environment)
            else -> CheckOutcome.Pass
        }
        is PathConstraint -> when (constraint.name) {
            "unique" -> checkUnique(constraint.path, input, environment)
            "equal", "notEqual" -> checkEquality(constraint.name, constraint.path, input, environment)
            else -> CheckOutcome.Pass
        }
        is CrossConstraint -> checkCross(constraint.path, constraint.value, input, environment)
    }
}

/** `required` fails when the field holds nothing (Spec-10.8). */
private fun checkRequired(input: FieldValidationInput): CheckOutcome =
    if (satisfiesRequired(input.content)) {
        CheckOutcome.Pass
    } else {
        CheckOutcome.Fail(
            code = "E-VAL-01",
            message = "the question is required and has not been answered",
            messageKey = "validation.required",
        )
    }

/** `accepted` fails unless the content is exactly the boolean `true` (Spec-10.9). */
private fun checkAccepted(input: FieldValidationInput): CheckOutcome {
    if (input.content == Content.VALUE && input.value == Value.Flag(true)) return CheckOutcome.Pass
    val notAnswered = input.content == Content.EMPTY
    return CheckOutcome.Fail(
        code = "E-VAL-04",
        message = if (notAnswered) "the question was not answered" else "the question was not agreed to",
        messageKey = if (notAnswered) "validation.accepted.notAnswered" else "validation.accepted.notAgreed",
    )
}

/** A value-based constraint is vacuous when the field holds nothing. */
private fun isVacuous(input: FieldValidationInput): Boolean = input.content == Content.EMPTY

/** `min` and `max` compare the value with a bound. */
private fun checkNumeric(
    name: String,
    boundExpression: Expression,
    input: FieldValidationInput,
    context: ConstraintContext,
    environment: ValidationEnvironment,
): CheckOutcome {
    if (isVacuous(input)) return CheckOutcome.Pass
    val bound = environment.evaluate(boundExpression, context)
    if (isError(bound)) return CheckOutcome.Error
    if (isAbsent(bound)) return CheckOutcome.Deferred

    val comparison = compareDataPlane(input.value, bound)
    if (comparison == null) return CheckOutcome.Pass

    val failed = if (name == "min") comparison < 0 else comparison > 0
    if (!failed) return CheckOutcome.Pass
    return CheckOutcome.Fail(
        code = "E-VAL-02",
        message = if (name == "min") "the value is below the permitted bound" else "the value is above the permitted bound",
        messageKey = "validation.$name",
    )
}

/** `minLength` and `maxLength` count the scalar values of the NFC form (Spec-5.35). */
private fun checkLength(
    name: String,
    boundExpression: Expression,
    input: FieldValidationInput,
    context: ConstraintContext,
    environment: ValidationEnvironment,
): CheckOutcome {
    if (isVacuous(input)) return CheckOutcome.Pass
    val text = (input.value as? Value.Text)?.value ?: return CheckOutcome.Pass

    val bound = environment.evaluate(boundExpression, context)
    if (isError(bound)) return CheckOutcome.Error
    if (isAbsent(bound)) return CheckOutcome.Deferred

    val limit = numericValue(bound) ?: return CheckOutcome.Pass
    if (limit.stripTrailingZeros().scale() > 0) return CheckOutcome.Pass
    val length = text.codePointCount(0, text.length).toBigInteger()
    val comparison = limit.toBigInteger()

    val failed = if (name == "minLength") length < comparison else length > comparison
    if (!failed) return CheckOutcome.Pass
    return CheckOutcome.Fail(
        code = "E-VAL-02",
        message = if (name == "minLength") {
            "the value's length is shorter than permitted"
        } else {
            "the value's length is longer than permitted"
        },
        messageKey = "validation.$name",
    )
}

/** `pattern` matches the value against a regular expression (Spec-6.39). */
private fun checkPattern(
    patternExpression: Expression,
    input: FieldValidationInput,
    context: ConstraintContext,
    environment: ValidationEnvironment,
): CheckOutcome {
    if (isVacuous(input)) return CheckOutcome.Pass
    val text = (input.value as? Value.Text)?.value ?: return CheckOutcome.Pass

    val pattern = environment.evaluate(patternExpression, context)
    if (isError(pattern)) return CheckOutcome.Error
    val source = (pattern as? Value.Text)?.value ?: return CheckOutcome.Deferred

    if (PatternDialect.matches(text, source)) return CheckOutcome.Pass
    return CheckOutcome.Fail(
        code = "E-VAL-02",
        message = "the value does not match the required pattern",
        messageKey = "validation.pattern",
    )
}

/** `email`, `phone` and `url` are checked against the grammars of this implementation. */
private fun checkFormat(name: String, input: FieldValidationInput): CheckOutcome {
    if (isVacuous(input)) return CheckOutcome.Pass
    val text = (input.value as? Value.Text)?.value ?: return CheckOutcome.Pass

    if (Formats.matches(name, text)) return CheckOutcome.Pass
    if (name == "phone" && !Formats.hasE164DigitCount(text)) {
        return CheckOutcome.Fail(
            code = "E-VAL-02",
            message = "the value is not a valid phone",
            messageKey = "validation.format.phone",
        )
    }
    return CheckOutcome.Fail(
        code = "E-VAL-02",
        message = "the value is not a valid $name",
        messageKey = "validation.format.$name",
    )
}

/** `unique` fails when another field at the path holds the same value. */
private fun checkUnique(
    path: List<String>,
    input: FieldValidationInput,
    environment: ValidationEnvironment,
): CheckOutcome {
    if (isVacuous(input)) return CheckOutcome.Pass
    for (peer in environment.peers(path)) {
        if (valuesEqual(input.value, peer)) {
            return CheckOutcome.Fail(
                code = "E-VAL-02",
                message = "the value is not unique",
                messageKey = "validation.unique",
            )
        }
    }
    return CheckOutcome.Pass
}

/** `in` and `notIn` compare the value with a list of values. */
private fun checkMembership(
    name: String,
    values: List<Expression>,
    input: FieldValidationInput,
    context: ConstraintContext,
    environment: ValidationEnvironment,
): CheckOutcome {
    if (isVacuous(input)) return CheckOutcome.Pass

    val listed = mutableListOf<Value>()
    for (expression in values) {
        val value = environment.evaluate(expression, context)
        if (isError(value)) return CheckOutcome.Error
        if (isAbsent(value)) return CheckOutcome.Deferred
        listed += value
    }

    val present = listed.any { valuesEqual(it, input.value) }
    val failed = if (name == "in") !present else present
    if (!failed) return CheckOutcome.Pass
    return CheckOutcome.Fail(
        code = "E-VAL-02",
        message = "the value is not among the permitted values",
        messageKey = "validation.$name",
    )
}

/** `multipleOf` fails when the value is not a multiple of the step. */
private fun checkMultipleOf(
    divisorExpression: Expression,
    input: FieldValidationInput,
    context: ConstraintContext,
    environment: ValidationEnvironment,
): CheckOutcome {
    if (isVacuous(input)) return CheckOutcome.Pass
    val value = numericValue(input.value) ?: return CheckOutcome.Pass

    val divisor = environment.evaluate(divisorExpression, context)
    if (isError(divisor)) return CheckOutcome.Error
    if (isAbsent(divisor)) return CheckOutcome.Deferred
    val step = numericValue(divisor) ?: return CheckOutcome.Pass
    if (step.compareTo(BigDecimal.ZERO) == 0) return CheckOutcome.Pass

    if (value.remainder(step).compareTo(BigDecimal.ZERO) == 0) return CheckOutcome.Pass
    return CheckOutcome.Fail(
        code = "E-VAL-02",
        message = "the value is not a multiple of the required step",
        messageKey = "validation.multipleOf",
    )
}

/** `equal` and `notEqual` compare the value with another field. */
private fun checkEquality(
    name: String,
    path: List<String>,
    input: FieldValidationInput,
    environment: ValidationEnvironment,
): CheckOutcome {
    val other = environment.read(path)
    if (isError(other)) return CheckOutcome.Error
    // Spec-10.33: a comparison with an absent value is absent, and cannot be judged.
    if (isAbsent(input.value) || isAbsent(other)) return CheckOutcome.Deferred

    val equal = valuesEqual(input.value, other)
    val failed = if (name == "equal") !equal else equal
    if (!failed) return CheckOutcome.Pass
    return CheckOutcome.Fail(
        code = "E-VAL-03",
        message = "the value does not match '${path.joinToString(".")}'",
        messageKey = "validation.$name",
    )
}

/** `cross` fails when the value differs from another field. */
private fun checkCross(
    path: List<String>,
    code: String,
    input: FieldValidationInput,
    environment: ValidationEnvironment,
): CheckOutcome {
    val other = environment.read(path)
    if (isError(other)) return CheckOutcome.Error
    // Spec-10.33: a comparison with an absent value is absent, and cannot be judged.
    if (isAbsent(input.value) || isAbsent(other)) return CheckOutcome.Deferred

    if (valuesEqual(input.value, other)) return CheckOutcome.Pass
    return CheckOutcome.Fail(
        code = "E-VAL-03",
        message = if (code.isNotEmpty()) code else "the value does not match the other field",
        messageKey = "validation.cross",
    )
}

/** `custom` returns `true` (valid), a string (an error message) or `null` (valid) (Spec-10.6). */
private fun checkCustom(
    expression: Expression,
    context: ConstraintContext,
    environment: ValidationEnvironment,
): CheckOutcome {
    val result = environment.evaluate(expression, context)
    if (isError(result)) return CheckOutcome.Error
    if (result == Value.Flag(true) || result == Value.Unknown) return CheckOutcome.Pass
    if (result is Value.Text) {
        return CheckOutcome.Fail(code = "E-VAL-02", message = result.value, messageKey = "validation.custom")
    }
    return CheckOutcome.Fail(
        code = "E-VAL-02",
        message = "the constraint failed",
        messageKey = "validation.custom",
    )
}

/**
 * An ordered comparison over the data plane's comparable values.
 *
 * The comparison is null when the values are not comparable, and then the constraint
 * does not fail.
 */
private fun compareDataPlane(left: Value, right: Value): Int? {
    val leftNumber = numericValue(left)
    val rightNumber = numericValue(right)
    if (leftNumber != null && rightNumber != null) return leftNumber.compareTo(rightNumber)
    val leftInstant = instantOfMoment((left as? Value.Text)?.value ?: "")
    val rightInstant = instantOfMoment((right as? Value.Text)?.value ?: "")
    if (leftInstant != null && rightInstant != null) return leftInstant.compareTo(rightInstant)
    return null
}
