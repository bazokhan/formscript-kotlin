package io.trugraph.formscript.validation

import io.trugraph.formscript.engine.Validity

/** The judgement of one field, with the path it was judged at. */
data class FormFieldValidation(
    val path: List<String>,
    val result: FieldValidationResult,
)

/** What the form judgement needs to know. */
data class FormValidationInput(
    /** The form's `strict` property (Spec-10.14). */
    val strict: Boolean,
    /** Every field of the form, in document order. */
    val fields: List<FormFieldValidation>,
)

/** The judgement of the form as a whole. */
data class FormValidationResult(
    /** The value of `$form.valid` (Spec-10.17, Spec-5.13). */
    val valid: Boolean,
    /** Whether the form may be submitted (Spec-10.13, Spec-10.14). */
    val submittable: Boolean,
    /** The first failing field, in document order (Spec-10.16). */
    val firstFailing: List<String>?,
    val invalidFields: List<List<String>>,
    val pendingFields: List<List<String>>,
    /** Every failure of every field, in document order (Spec-10.5). */
    val violations: List<Violation>,
    /** Every deferred constraint, reported as `E-VAL-05` (Spec-5.12). */
    val deferred: List<Violation>,
)

/** Judges the form as a whole; `valid` never depends on `strict` (Spec-10.15). */
fun judgeForm(input: FormValidationInput): FormValidationResult {
    val invalidFields = mutableListOf<List<String>>()
    val pendingFields = mutableListOf<List<String>>()
    val violations = mutableListOf<Violation>()
    val deferred = mutableListOf<Violation>()

    for (field in input.fields) {
        val validity: Validity = field.result.validity
        if (validity == Validity.INVALID) invalidFields += field.path
        if (validity == Validity.PENDING) pendingFields += field.path
        violations += field.result.violations
        deferred += field.result.deferred
    }

    val valid = invalidFields.isEmpty()
    val submittable = valid && (!input.strict || pendingFields.isEmpty())

    return FormValidationResult(
        valid = valid,
        submittable = submittable,
        firstFailing = invalidFields.firstOrNull(),
        invalidFields = invalidFields,
        pendingFields = pendingFields,
        violations = violations,
        deferred = deferred,
    )
}
