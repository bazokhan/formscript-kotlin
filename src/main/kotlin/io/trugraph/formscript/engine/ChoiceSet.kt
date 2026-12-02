package io.trugraph.formscript.engine

import io.trugraph.formscript.runtime.Value

/** The status of a source (Spec-6.3); a resolved source is `ready`. */
enum class SourceStatus { IDLE, PENDING, READY, ERROR }

/** The status of an action (Spec-11.2); a normal derived value a form can branch on. */
enum class ActionStatus { IDLE, PENDING, SUCCESS, ERROR }

/** An option of a materialised choice set (Spec-4.26). */
data class ChoiceOption(val key: String, val label: String? = null)

/**
 * The choice set of a field (Spec-4.26, Spec-4.27).
 *
 * The set comes either from the field's `options` attribute or from the value
 * of the source it names. A source that has not resolved leaves the set empty
 * and marks it pending rather than invalid (Spec-11.7).
 */
data class ChoiceSet(
    val options: List<ChoiceOption>,
    /** The source the choice set came from, or null when the field declares `options`. */
    val source: String?,
    /** True while the source has not resolved (Spec-11.7). */
    val pending: Boolean,
)

/** The options a source yields (Spec-4.26). */
fun materialiseOptions(value: Value): List<ChoiceOption> {
    val items = value as? Value.Items ?: return emptyList()
    val options = mutableListOf<ChoiceOption>()
    for (entry in items.items) {
        if (entry is Value.Text) {
            options += ChoiceOption(java.text.Normalizer.normalize(entry.value, java.text.Normalizer.Form.NFC))
            continue
        }
        val record = entry as? Value.Record ?: continue
        val key = (record.entries["value"] as? Value.Text)?.value ?: continue
        options += ChoiceOption(
            java.text.Normalizer.normalize(key, java.text.Normalizer.Form.NFC),
            (record.entries["label"] as? Value.Text)?.value?.let { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFC) },
        )
    }
    return options
}
