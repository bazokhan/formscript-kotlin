package io.trugraph.formscript.engine

import io.trugraph.formscript.analysis.Calendar
import io.trugraph.formscript.analysis.BuiltinContext
import io.trugraph.formscript.analysis.Diagnostic
import io.trugraph.formscript.analysis.Evaluator
import io.trugraph.formscript.analysis.Scope
import io.trugraph.formscript.analysis.resolveReference
import io.trugraph.formscript.ast.Document
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.ReferenceExpression
import io.trugraph.formscript.ast.RuntimeExpression
import io.trugraph.formscript.ast.SelectorExpression
import io.trugraph.formscript.ast.TypeReference
import io.trugraph.formscript.runtime.Value
import io.trugraph.formscript.validation.ConstraintContext
import io.trugraph.formscript.validation.FieldValidationInput
import io.trugraph.formscript.validation.FormFieldValidation
import io.trugraph.formscript.validation.FormValidationInput
import io.trugraph.formscript.validation.FormValidationResult
import io.trugraph.formscript.validation.ValidationEnvironment
import io.trugraph.formscript.validation.Violation
import io.trugraph.formscript.validation.evaluateField
import io.trugraph.formscript.validation.judgeForm
import java.math.BigDecimal
import java.time.Instant

/** An assignment of a value to a field (Spec-9.6, step 2). */
data class Assignment(val path: List<String>, val value: Value, val raw: String? = null)

/** A change to the shape of a repeat (Spec-9.12). */
sealed interface RepeatMutation {
    /** Adds one element to the end of the repeat. */
    data object Add : RepeatMutation

    /** Removes the element at an index and shifts the rest down (Spec-7.11). */
    data class Remove(val index: Int) : RepeatMutation

    /** Moves an element to another index (Spec-7.11). */
    data class Swap(val from: Int, val to: Int) : RepeatMutation
}

/** The inputs a transaction runs against (Spec-5.41). */
data class EngineOptions(
    /** The `$env` values. */
    val environment: Map<String, Value> = emptyMap(),
    /** The `$user` values. */
    val user: Map<String, Value> = emptyMap(),
    /** The transaction timestamp; fixed for the whole transaction (Spec-9.8). */
    val now: () -> Instant = { Instant.EPOCH },
    val locale: String = "en",
    /** The text catalogue of the form. */
    val text: ((String, List<String>) -> String?)? = null,
    /** The status of an action, supplied by the host (Spec-6.3, Spec-11.2). */
    val actionStatus: (String) -> ActionStatus? = { null },
    /** The status of a source, supplied by the host (Spec-6.3, Spec-11.7). */
    val sourceStatus: (String) -> SourceStatus? = { null },
    /** The value a source produced, supplied by the host (Spec-4.26, Spec-11.7). */
    val sourceValue: (String) -> Value? = { null },
    /**
     * Who is acting, asked once per transaction and recorded in the journal.
     * The engine never invents an actor: a host that names none gets `null`.
     */
    val actor: (() -> String?)? = null,
    /** Record a transaction journal (Spec-9.16). Off unless the host asks for it. */
    val journal: Boolean = false,
)

/** The result of a transaction. */
data class TransactionResult(
    val committed: Boolean,
    val diagnostics: List<Diagnostic>,
    /** The projected output document, or null when none may be produced. */
    val output: Map<String, Any?>?,
    /** The non-blocking notices raised by the transaction (Spec-9.10). */
    val notices: List<String>,
    /** Every failure of every field, in document order (Spec-10.5). */
    val violations: List<Violation> = emptyList(),
    /** The failures that may be shown to the user (Spec-10.4). */
    val displayable: List<Violation> = emptyList(),
    /** The constraints that could not be judged (Spec-5.12, Spec-10.33). */
    val deferred: List<Violation> = emptyList(),
    /** The judgement of the form (Spec-10.13). */
    val validity: FormValidationResult? = null,
)

/** The context an expression is evaluated in. */
private class EvaluationContext(
    val now: Instant,
    val instance: Int,
    /** The 1-based position of the current element within its repeat (Spec-6.54). */
    val position: Int?,
    val subject: Value,
    /** The scope the expression is written in; a reference walks outward from it (Spec-6.20). */
    val scope: Scope,
)

/**
 * The reactive evaluation engine of §9; the eight steps of Spec-9.6 run in order.
 *
 * The data plane is what this runtime implements: the values, the applicability and
 * the output projection. The validity judgement of §10 is the next step of the port.
 */
class Engine(
    document: Document,
    val options: EngineOptions = EngineOptions(),
) {

    val model: FormModel = buildFormModel(document)

    private var state = RuntimeState()
    private var graph = buildDependencyGraph(model, emptyMap())
    /** The timestamp of the current transaction (Spec-9.8). */
    private var currentNow: Instant = Instant.EPOCH
    private var formOutput: Map<String, Any?>? = null
    /** The transaction journal, when the host asked for one (Spec-9.16). */
    private var journal: TransactionJournal? = null

  /** The judgement of every field, in document order (Spec-10.5). */
  private var fieldJudgements: List<FormFieldValidation> = emptyList()
    private var formValidity = FormValidationResult(
        valid = true,
        submittable = true,
        firstFailing = null,
        invalidFields = emptyList(),
        pendingFields = emptyList(),
        violations = emptyList(),
        deferred = emptyList(),
    )
    private val evaluatingStates = mutableSetOf<String>()

    init {
        initialize()
        // The journal starts from the state the document is in once it is built;
        // the transaction that built it is not a host action and is not recorded.
        if (options.journal) {
            journal = TransactionJournal(model.version, model.profile, stateDigest(exportSnapshot()))
        }
    }

    /** The value of a field, as an expression sees it. */
    fun valueOf(path: List<String>): Value {
        val entity = model.byKey[path.joinToString(".")] ?: return Value.Unknown
        val index = indexFor(entity, EvaluationContext(options.now(), 0, null, Value.Unknown, model.rootScope))
            ?: return Value.Unknown
        return readValue(entity, index)
    }

    /** The output document of the last committed transaction. */
    fun output(): Map<String, Any?>? = formOutput

    /** The journal entries, oldest first; empty when the host asked for none. */
    fun journalEntries(): List<JournalEntry> = journal?.entries ?: emptyList()

    /** The journal as a document a host can store, export or hand to an auditor. */
    fun exportJournal(): JournalDocument? = journal?.export()

    /**
     * The value a field instance holds, as an expression sees it (Spec-5.8).
     *
     * The path is the instance address, so `household.0.name` and `household.1.name`
     * are different fields (Spec-10.4).
     */
    fun valueAt(address: List<String>): Value {
        val target = targetOf(address) ?: return Value.Unknown
        return readValue(target.first, target.second)
    }

    /**
     * The address a field instance is judged under (Spec-10.4).
     *
     * A field outside a repeat keeps its model path. A field inside a repeat inserts
     * the instance index after the repeat path.
     */
    fun addressOf(key: String, index: Int): List<String> {
        val entity = model.byKey[key] ?: return listOf(key)
        return instanceAddress(entity, index)
    }

    /** The current validity judgement (Spec-10.13). */
    fun validity(): FormValidationResult = formValidity

    /**
     * The judgement of every field, in document order.
     *
     * The form-level judgement is a summary; this is the detail behind it, and a
     * renderer needs it to know which field to point at (Spec-15.4).
     */
    fun fieldValidities(): List<FormFieldValidation> = fieldJudgements

    /** The runtime state of a field, or null when the path names no field (Spec-8.25). */
    fun stateOf(path: List<String>): FieldRuntime? {
        val target = targetOf(path) ?: return null
        return state.get(target.first.key, target.second)
    }

    /** The choice set of a field, materialised on demand (Spec-4.26, Spec-4.27). */
    fun choiceSetOf(path: List<String>): ChoiceSet? {
        val target = targetOf(path) ?: return null
        return choiceSetFor(target.first)
    }

    private fun choiceSetFor(entity: FieldModel): ChoiceSet {
        val source = entity.optionsFrom
        if (source == null) return ChoiceSet(declaredOptions(entity), null, false)
        val status = options.sourceStatus(source)
        val value = options.sourceValue(source)
        if (value == null) {
            // Spec-11.7: the choice set is empty until the source resolves.
            return ChoiceSet(emptyList(), source, status != SourceStatus.ERROR)
        }
        return ChoiceSet(materialiseOptions(value), source, false)
    }

    private fun declaredOptions(entity: FieldModel): List<ChoiceOption> {
        val context = EvaluationContext(currentNow, 0, null, Value.Unknown, entity.scope)
        return entity.options.map { option ->
            val label = if (option.expression != null) {
                (evaluate(option.expression, context) as? Value.Text)?.value
            } else {
                option.label
            }
            ChoiceOption(option.key, label)
        }
    }

    /** Applies user input and runs a transaction. */
    fun applyInput(assignments: List<Assignment>): TransactionResult {
        val backup = state
        state = cloneState(backup)
        val timestamp = options.now()
        currentNow = timestamp

        val changed = mutableListOf<String>()
        val diagnostics = mutableListOf<Diagnostic>()
        val notices = mutableListOf<String>()
        val assignedMembers = mutableMapOf<String, MutableList<String>>()
        var holdersChanged = false

        for (assignment in assignments) {
            val target = targetOf(assignment.path)
            if (target == null) {
                diagnostics += Diagnostic(
                    "E-REF-01",
                    "'${assignment.path.joinToString(".")}' is not a declared field",
                )
                continue
            }
            val entity = target.first
            if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) {
                diagnostics += Diagnostic("E-REF-01", "'${entity.key}' does not hold a value")
                continue
            }

            val relation = relationOf(entity.key)
            val derived = entity.valueExpression != null

            if (derived && !entity.overridable && relation == null) {
                val notice = "'${entity.key}' is a derived field; the write was rejected"
                notices += notice
                diagnostics += Diagnostic("E-STATE-01", notice, "warning")
                continue
            }

            if (relation != null) {
                val members = assignedMembers.getOrPut(relation.name) { mutableListOf() }
                members += entity.key
                if (members.size > 1) {
                    diagnostics += Diagnostic(
                        "E-REL-02",
                        "two members of the relation '${relation.name}' were assigned in one transaction",
                    )
                    state = backup
                    graph = buildDependencyGraph(model, state.holderEntries())
                    return TransactionResult(false, diagnostics, formOutput, notices)
                }
                if (state.holderOf(relation.name) != entity.key) {
                    state.setHolder(relation.name, entity.key)
                    holdersChanged = true
                }
                changed += relationNodeId(relation.name, entity.key)
            }

            val coerced = coerceInput(assignment.value, entity.type)
            val runtime = FieldRuntime(
                content = if (coerced.first) contentOf(coerced.second) else Content.UNPARSED,
                touched = true,
                applicability = state.get(entity.key, target.second).applicability,
                value = if (coerced.first) coerced.second else Value.Unknown,
                raw = assignment.raw ?: if (coerced.first) null else rawText(assignment.value),
                source = if (entity.overridable) OverrideSource.MANUAL else OverrideSource.COMPUTED,
            )
            state.set(entity.key, target.second, runtime)
            changed += valueNodeId(entity.key)
        }

        if (holdersChanged) graph = buildDependencyGraph(model, state.holderEntries())

        return runTransaction(
            timestamp,
            changed,
            diagnostics,
            notices,
            JournalRecord(
                JournalOperation.INPUT,
                assignments.map { JournalAssignment(it.path.joinToString("."), snapshotValue(it.value)) },
                null,
            ),
        )
    }

    /** Validates and projects the form for submission (Spec-10.13). */
    fun submit(): TransactionResult {
        currentNow = options.now()
        return runTransaction(
            currentNow,
            emptyList(),
            emptyList(),
            emptyList(),
            JournalRecord(JournalOperation.SUBMIT, emptyList(), null),
        )
    }

    /** Changes the shape of a repeat and runs a transaction (Spec-9.12). */
    fun mutateRepeat(path: List<String>, mutation: RepeatMutation): TransactionResult {
        val key = path.joinToString(".")
        val entity = model.byKey[key]
        if (entity == null || entity.kind != EntityKind.REPEAT) {
            return TransactionResult(
                false,
                listOf(Diagnostic("E-REF-01", "'$key' is not a repeat")),
                formOutput,
                emptyList(),
            )
        }

        val backup = state
        state = cloneState(backup)
        val timestamp = options.now()
        currentNow = timestamp

        val changed = mutableListOf<String>()
        val count = state.repeatCount(key)
        val max = entity.declaration?.max

        when (mutation) {
            RepeatMutation.Add -> {
                if (max != null && count >= max) {
                    state = backup
                    return TransactionResult(
                        false,
                        listOf(Diagnostic("E-BOUND-05", "'$key' already holds its maximum of $max elements")),
                        formOutput,
                        emptyList(),
                    )
                }
                state.setRepeatCount(key, count + 1)
                growCells(entity, count + 1)
            }

            is RepeatMutation.Remove -> {
                if (mutation.index < 0 || mutation.index >= count) {
                    state = backup
                    return TransactionResult(
                        false,
                        listOf(Diagnostic("E-EVAL-04", "no element at index ${mutation.index}")),
                        formOutput,
                        emptyList(),
                    )
                }
                state.setRepeatCount(key, count - 1)
                removeCellAt(entity, mutation.index)
            }

            is RepeatMutation.Swap -> {
                if (mutation.from < 0 || mutation.from >= count || mutation.to < 0 || mutation.to >= count) {
                    state = backup
                    return TransactionResult(
                        false,
                        listOf(Diagnostic("E-EVAL-04", "the reorder is out of range")),
                        formOutput,
                        emptyList(),
                    )
                }
                swapCells(entity, mutation.from, mutation.to)
            }
        }

        changed += collectionNodeId(key)
        changed += countNodeId(key)
        changed += structuralChangeNodes(entity)
        val detail = when (mutation) {
            RepeatMutation.Add -> "add"
            is RepeatMutation.Remove -> "remove"
            is RepeatMutation.Swap -> "swap"
        }
        return runTransaction(
            timestamp,
            changed,
            emptyList(),
            emptyList(),
            JournalRecord(JournalOperation.REPEAT, emptyList(), detail),
        )
    }

    /**
     * The nodes a change to the shape of a repeat dirties (Spec-9.12).
     *
     * An element added to a repeat is a new instance of every entity the repeat
     * holds, so their values and their guards are read again in the new element.
     */
    private fun structuralChangeNodes(repeat: FieldModel): List<String> {
        val nodes = mutableListOf<String>()
        for (entity in model.entities) {
            if (!isUnder(entity.path, repeat.path)) continue
            if (entity.kind == EntityKind.REPEAT) {
                nodes += collectionNodeId(entity.key)
                nodes += countNodeId(entity.key)
                continue
            }
            nodes += producerNodeIds(entity.key)
            nodes += applicabilityNodeId(entity.key)
        }
        return nodes
    }

    /** The nodes that hold an entity's value. */
    private fun producerNodeIds(key: String): List<String> =
        graph.nodes
            .filter { it.key == key && it.kind in PRODUCER_KINDS }
            .map { it.id }

    /**
     * The state of the form as a snapshot (Spec-8.24).
     *
     * Every field instance is recorded with its content, its touched flag, its
     * applicability and its override source, together with the held member of
     * every relation and the size of every repeat.
     */
    fun exportSnapshot(): FormSnapshot {
        val fields = mutableListOf<SnapshotField>()
        for (entity in model.entities) {
            if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
            val count = instanceCount(entity)
            for (index in 0 until count) {
                val runtime = state.get(entity.key, index)
                fields += SnapshotField(
                    path = entity.key,
                    index = index,
                    content = runtime.content,
                    touched = runtime.touched,
                    applicability = if (isApplicable(entity, index)) {
                        Applicability.APPLICABLE
                    } else {
                        Applicability.INAPPLICABLE
                    },
                    source = runtime.source,
                    value = snapshotValue(runtime.value),
                )
            }
        }
        return FormSnapshot(
            version = model.version,
            profile = model.profile,
            page = null,
            fields = fields,
            relations = model.relations.map { relation ->
                RelationSnapshot(relation.name, state.holderOf(relation.name) ?: relation.hold.joinToString("."))
            },
            repeats = model.entities
                .filter { it.kind == EntityKind.REPEAT }
                .map { RepeatSnapshot(it.key, state.repeatCount(it.key)) },
        )
    }

    /**
     * Restores a snapshot (Spec-8.28).
     *
     * The restore is a transaction: the state is put back, and the transaction
     * recomputes the validity of the form, so a restored form is judged as any
     * other form is.
     */
    fun restore(snapshot: FormSnapshot): TransactionResult {
        if (snapshot.version != model.version) {
            return TransactionResult(
                false,
                listOf(
                    Diagnostic(
                        "E-VER-01",
                        "the snapshot's document version '${snapshot.version}' is not implemented",
                    ),
                ),
                formOutput,
                emptyList(),
            )
        }
        if (snapshot.profile != model.profile) {
            return TransactionResult(
                false,
                listOf(
                    Diagnostic(
                        "E-VER-01",
                        "the snapshot's profile '${snapshot.profile}' is not implemented",
                    ),
                ),
                formOutput,
                emptyList(),
            )
        }

        val backup = state
        state = cloneState(backup)
        val timestamp = options.now()
        currentNow = timestamp

        val changed = mutableListOf<String>()
        for (field in snapshot.fields) {
            val entity = model.byKey[field.path] ?: continue
            state.resize(entity.key, field.index + 1)
            state.set(
                entity.key,
                field.index,
                FieldRuntime(
                    content = field.content,
                    touched = field.touched,
                    // The snapshot holds the effective applicability (Spec-8.2). Only an
                    // entity with a gate of its own stores one; for every other entity the
                    // effective value follows the enclosing chain.
                    applicability = if (entity.whenExpression != null) field.applicability else Applicability.APPLICABLE,
                    value = restoreValue(field.value, entity.type),
                    raw = null,
                    source = field.source,
                ),
            )
            changed += valueNodeId(entity.key)
        }
        for (repeat in snapshot.repeats) {
            state.setRepeatCount(repeat.path, repeat.count)
            changed += collectionNodeId(repeat.path)
            changed += countNodeId(repeat.path)
        }
        for (relation in snapshot.relations) {
            state.setHolder(relation.name, relation.held)
        }
        graph = buildDependencyGraph(model, state.holderEntries())

        return runTransaction(
            timestamp,
            changed,
            emptyList(),
            emptyList(),
            JournalRecord(JournalOperation.RESTORE, emptyList(), "${snapshot.fields.size} fields"),
        )
    }

    /** Grows the cells of the entities inside a repeat (Spec-9.12). */
    private fun growCells(repeat: FieldModel, count: Int) {
        for (entity in model.entities) {
            val inner = model.enclosingRepeat(entity.path) ?: continue
            if (inner.key != repeat.key) continue
            state.resize(entity.key, count)
        }
    }

    /** Removes one element of the entities inside a repeat (Spec-7.11). */
    private fun removeCellAt(repeat: FieldModel, index: Int) {
        for (entity in model.entities) {
            val inner = model.enclosingRepeat(entity.path) ?: continue
            if (inner.key != repeat.key) continue
            state.splice(entity.key, index, 1)
        }
    }

    /** Swaps two elements of the entities inside a repeat (Spec-7.11). */
    private fun swapCells(repeat: FieldModel, from: Int, to: Int) {
        for (entity in model.entities) {
            val inner = model.enclosingRepeat(entity.path) ?: continue
            if (inner.key != repeat.key) continue
            state.swap(entity.key, from, to)
        }
    }

    /** The transactions of §9.6. */
    private fun runTransaction(
        timestamp: Instant,
        changed: List<String>,
        diagnostics: List<Diagnostic>,
        notices: List<String>,
        record: JournalRecord? = null,
    ): TransactionResult {
        val allDiagnostics = diagnostics.toMutableList()

        // Step 3 and 4: the dirty closure and the topological order.
        val dirty = graph.dirtyFrom(changed + FORM_VALID_NODE_ID)
        val order = graph.topologicalOrder(dirty)

        // Step 5: a single evaluation pass (Spec-9.7).
        for (nodeId in order) {
            val node = graph.nodeById[nodeId] ?: continue
            val failure = evaluateNode(node, timestamp)
            if (failure != null) {
                allDiagnostics += failure
                return TransactionResult(false, allDiagnostics, formOutput, notices)
            }
        }

        // A source that failed carries its failure (Spec-11.11); a source that
        // yielded no values carries nothing.
        allDiagnostics += sourceFailures()

        // Step 6: validity.
        val choiceFailure = checkChoiceSets()
        if (choiceFailure != null) {
            allDiagnostics += choiceFailure
            return TransactionResult(false, allDiagnostics, formOutput, notices)
        }

        val validity = judgeValidity()
        for (deferred in validity.deferred) {
            allDiagnostics += Diagnostic("E-VAL-05", deferred.message, "warning")
        }

        // Step 7: the output projection.
        val output = projectOutput()

        // Step 8: commit.
        formValidity = validity
        formOutput = output

        // The history of the form, when the host asked for one (Spec-9.16). A
        // transaction that was refused records nothing: the form did not change.
        val journalNow = journal
        if (journalNow != null && record != null) {
            journalNow.append(
                JournalAppend(
                    operation = record.operation,
                    actor = options.actor?.invoke(),
                    at = Calendar.instantText(timestamp),
                    assignments = record.assignments,
                    detail = record.detail,
                    changed = changed,
                    after = stateDigest(exportSnapshot()),
                ),
            )
        }

        return TransactionResult(
            committed = true,
            diagnostics = allDiagnostics,
            output = output,
            notices = notices,
            violations = validity.violations,
            displayable = displayableViolations(validity),
            deferred = validity.deferred,
            validity = validity,
        )
    }

    /**
     * The failures of the sources a field depends on (Spec-11.11).
     *
     * A source that failed carries its failure; a source that yielded no values
     * carries nothing. The failure is a notice and not a failure of the
     * transaction: the fields that depend on the source are left without a
     * choice set, and the form still works (Spec-11.7). One failure is
     * reported once, however many fields depend on the source.
     */
    private fun sourceFailures(): List<Diagnostic> {
        val failures = mutableListOf<Diagnostic>()
        val reported = mutableSetOf<String>()
        for (entity in model.entities) {
            if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
            val source = entity.optionsFrom ?: continue
            if (options.sourceStatus(source) != SourceStatus.ERROR) continue
            if (!reported.add(source)) continue
            failures += Diagnostic(
                "E-IO-01",
                "the source '$source' could not be fetched",
                "warning",
            )
        }
        return failures
    }

    /** A value of a source outside the enum of the field it feeds is `E-TYPE-04` (Spec-4.28). */
    private fun checkChoiceSets(): Diagnostic? {
        for (entity in model.entities) {
            if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
            val source = entity.optionsFrom ?: continue
            val type = entity.type as? io.trugraph.formscript.ast.EnumType ?: continue
            for (option in choiceSetFor(entity).options) {
                if (type.options.any { it.key == option.key }) continue
                return Diagnostic(
                    "E-TYPE-04",
                    "the source '$source' yields '${option.key}', which is not an option of the enum '${entity.key}'",
                )
            }
        }
        return null
    }

    /** The failures that may be shown to the user (Spec-10.4). */
    private fun displayableViolations(validity: FormValidationResult): List<Violation> {
        val displayable = mutableListOf<Violation>()
        for (violation in validity.violations) {
            val target = targetOf(violation.path) ?: continue
            val runtime = state.get(target.first.key, target.second)
            if (runtime.touched || runtime.content == Content.FAILED) displayable += violation
        }
        return displayable
    }

    /**
     * Judges the form as a whole (Spec-10.13).
     *
     * Every field of the form is judged, in document order, and the form's validity
     * is the judgement of its fields.
     */
    private fun judgeValidity(): FormValidationResult {
        val fields = mutableListOf<FormFieldValidation>()
        for (entity in model.entities) {
            if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
            val count = instanceCount(entity)
            // Spec-10.30: the keys the field's choice set permits.
            val choiceSet = choiceSetFor(entity).options.map { it.key }
            for (index in 0 until count) {
                val runtime = state.get(entity.key, index)
                val path = instanceAddress(entity, index)
                val result = evaluateField(
                    FieldValidationInput(
                        path = path,
                        content = runtime.content,
                        touched = runtime.touched,
                        applicability = if (isApplicable(entity, index)) {
                            Applicability.APPLICABLE
                        } else {
                            Applicability.INAPPLICABLE
                        },
                        value = readValue(entity, index),
                        constraints = entity.constraints,
                        choiceSet = choiceSet,
                    ),
                    validationEnvironment(entity, index),
                )
                fields += FormFieldValidation(path, result)
            }
        }
        fieldJudgements = fields
        return judgeForm(FormValidationInput(strict = model.strict, fields = fields))
    }

    /** The context the constraints of a field are evaluated in (Spec-10.7). */
    private fun validationEnvironment(entity: FieldModel, index: Int): ValidationEnvironment =
        object : ValidationEnvironment {
            override fun evaluate(expression: Expression, context: ConstraintContext): Value =
                this@Engine.evaluate(
                    expression,
                    EvaluationContext(
                        now = currentNow,
                        instance = index,
                        position = positionOf(entity, index),
                        subject = context.value,
                        scope = entity.scope,
                    ),
                )

            override fun read(path: List<String>): Value {
                val target = targetOf(path)
                if (target != null) {
                    val targetIndex = indexFor(
                        target.first,
                        EvaluationContext(
                            now = currentNow,
                            instance = index,
                            position = positionOf(entity, index),
                            subject = Value.Unknown,
                            scope = entity.scope,
                        ),
                    ) ?: return Value.Unknown
                    return readValue(target.first, targetIndex)
                }
                val scoped = scopedEntity(
                    path,
                    EvaluationContext(
                        now = currentNow,
                        instance = index,
                        position = positionOf(entity, index),
                        subject = Value.Unknown,
                        scope = entity.scope,
                    ),
                ) ?: return Value.Unknown
                val scopedIndex = indexFor(
                    scoped,
                    EvaluationContext(
                        now = currentNow,
                        instance = index,
                        position = positionOf(entity, index),
                        subject = Value.Unknown,
                        scope = entity.scope,
                    ),
                ) ?: return Value.Unknown
                return readValue(scoped, scopedIndex)
            }

            override fun peers(path: List<String>): List<Value> {
                val target = targetOf(path) ?: return emptyList()
                val repeat = model.enclosingRepeat(target.first.path) ?: return emptyList()
                val count = state.repeatCount(repeat.key)
                val peers = mutableListOf<Value>()
                for (peer in 0 until count) {
                    if (peer == index) continue
                    peers += readValue(target.first, peer)
                }
                return peers
            }
        }

    /**
     * The address a field instance is validated under.
     *
     * A field outside a repeat keeps its model path. A field inside a repeat inserts
     * the instance index after the repeat path, so `household.0.name` and
     * `household.1.name` are distinct (Spec-10.4, Spec-7.11).
     */
    internal fun instanceAddress(entity: FieldModel, index: Int): List<String> {
        val repeat = entity.repeatPath
        if (repeat == null || repeat.isEmpty()) return entity.path
        return repeat + index.toString() + entity.path.drop(repeat.size)
    }

    // ---------------------------------------------------------------- evaluation

    private fun evaluateNode(node: GraphNode, timestamp: Instant): Diagnostic? {
        val entity = model.byKey[node.key]
        val count = if (entity != null) instanceCount(entity) else 1

        for (index in 0 until count) {
            val context = contextFor(entity, index, timestamp)
            val failure = evaluateNodeInstance(node, entity, index, context)
            if (failure != null) return failure
        }
        return null
    }

    private fun evaluateNodeInstance(
        node: GraphNode,
        entity: FieldModel?,
        index: Int,
        context: EvaluationContext,
    ): Diagnostic? = when (node.kind) {
        NodeKind.APPLICABILITY -> {
            if (entity == null || entity.whenExpression == null) return null
            val value = evaluate(entity.whenExpression, context)
            if (value === Value.Failure) {
                return Diagnostic(
                    "E-EVAL-07",
                    "the 'when' expression of '${entity.key}' produced the error value",
                )
            }
            val applicable = value == Value.Flag(true) && enclosingApplicable(entity, index)
            val runtime = state.get(entity.key, index)
            state.set(
                entity.key,
                index,
                runtime.copy(
                    applicability = if (applicable) Applicability.APPLICABLE else Applicability.INAPPLICABLE,
                ),
            )
            null
        }

        NodeKind.DERIVED -> {
            if (entity == null) return null
            if (node.property == "value") {
                val expression = entity.valueExpression ?: return null
                if (entity.overridable && state.get(entity.key, index).source == OverrideSource.MANUAL) return null
                val value = evaluate(expression, context)
                applyDerivedContent(entity, index, value)
                return null
            }
            if (node.property == "composition") {
                val composed = composeGroup(entity, index)
                val runtime = state.get(entity.key, index)
                state.set(
                    entity.key,
                    index,
                    runtime.copy(content = Content.VALUE, value = composed),
                )
                return null
            }
            null
        }

        NodeKind.RELATION -> {
            val relation = relationOf(node.key) ?: return null
            if (entity == null) return null
            val equation = relation.equations.firstOrNull { it.path.joinToString(".") == node.key }
                ?: return null
            val value = evaluate(equation.value, context)
            applyDerivedContent(entity, index, value)
            null
        }

        NodeKind.COLLECTION, NodeKind.VALUE, NodeKind.STATE -> null
    }

    private fun enclosingApplicable(entity: FieldModel?, index: Int): Boolean {
        var parent = entity?.parent
        while (parent != null) {
            // A repeat, and anything outside every repeat, has one state, at instance 0 (Spec-8.2).
            val parentIndex = if (parent.kind == EntityKind.REPEAT || parent.repeatPath.isNullOrEmpty()) 0 else index
            if (state.get(parent.key, parentIndex).applicability == Applicability.INAPPLICABLE) return false
            parent = parent.parent
        }
        return true
    }

    private fun applyDerivedContent(entity: FieldModel?, index: Int, value: Value) {
        if (entity == null) return
        val runtime = state.get(entity.key, index)
        state.set(
            entity.key,
            index,
            when {
                value === Value.Failure -> runtime.copy(content = Content.FAILED, value = Value.Failure)
                value === Value.Unknown || value === Value.Inapplicable ->
                    runtime.copy(content = Content.EMPTY, value = value)
                else -> runtime.copy(content = Content.VALUE, value = value)
            },
        )
    }

    private fun evaluate(expression: Expression, context: EvaluationContext): Value =
        evaluatorFor(context).evaluate(expression)

    private fun evaluatorFor(context: EvaluationContext): Evaluator = Evaluator(
        resolve = { path -> resolve(path, context) },
        resolvePath = { path -> resolvePath(path, context) },
        resolveNamespace = { namespace, path -> resolveNamespace(namespace, path) },
        subject = { context.subject },
        position = { context.position },
        context = BuiltinContext(
            now = { context.now },
            text = options.text,
            filledFields = { filledFields() },
            isActive = { path -> isActive(path) },
            shadow = { path -> shadow(path) },
            isOverridden = { path -> isOverridden(path) },
        ),
    )

    /**
     * The value a `$`-path yields (Spec-6.23).
     *
     * The `env` and `user` namespaces hold the values the host supplies (Spec-5.41),
     * and the `form` namespace holds the form's own answers.
     */
    private fun resolveNamespace(namespace: String, path: List<String>): Value = when (namespace) {
        "env" -> resolveEnvironmentPath(options.environment, path)
        "user" -> resolveEnvironmentPath(options.user, path)
        "form" -> when (path.firstOrNull()) {
            "id" -> Value.Text(model.name)
            "valid" -> Value.Flag(formValidity.valid)
            "output" -> outputValue()
            "version" -> Value.Text(model.version)
            else -> Value.Unknown
        }
        else -> {
            val declaration = model.rootScope.declarations[namespace]
            if (declaration?.kind == io.trugraph.formscript.analysis.DeclarationKind.ACTION) {
                return readStatus(options.actionStatus(namespace) ?: ActionStatus.IDLE, path)
            }
            if (declaration?.kind == io.trugraph.formscript.analysis.DeclarationKind.SOURCE) {
                return readStatus(options.sourceStatus(namespace) ?: SourceStatus.IDLE, path)
            }
            Value.Unknown
        }
    }

    /** The value a `$name.status` path reads; other paths do not resolve (Spec-6.3). */
    private fun readStatus(status: Any, path: List<String>): Value {
        if (path.size == 1 && path[0] == "status") {
            return Value.Text((status as Enum<*>).name.lowercase())
        }
        return Value.Unknown
    }

    /** A value of the `env` or `user` namespace. */
    private fun resolveEnvironmentPath(values: Map<String, Value>, path: List<String>): Value {
        if (path.isEmpty()) return Value.Unknown
        val head = values[path.first()] ?: return Value.Unknown
        var current = head
        for (segment in path.drop(1)) {
            val record = current as? Value.Record ?: return Value.Unknown
            current = record.entries[segment] ?: return Value.Unknown
        }
        return current
    }

    /** The last projected output document, as a value (Spec-4.35). */
    private fun outputValue(): Value {
        val output = formOutput ?: return Value.Unknown
        val entries = linkedMapOf<String, Value>()
        for ((key, value) in output) entries[key] = jsonToValue(value)
        return Value.Record(entries)
    }

    /** A value of the output document, as the data plane sees it. */
    private fun jsonToValue(value: Any?): Value = when (value) {
        null -> Value.Unknown
        is String -> Value.Text(value)
        is Boolean -> Value.Flag(value)
        is BigDecimal -> Value.Fraction(value)
        is Int -> Value.Whole(java.math.BigInteger.valueOf(value.toLong()))
        is Long -> Value.Whole(java.math.BigInteger.valueOf(value))
        is List<*> -> Value.Items(value.map { jsonToValue(it) })
        is Map<*, *> -> {
            val entries = linkedMapOf<String, Value>()
            for ((key, item) in value) entries[key.toString()] = jsonToValue(item)
            Value.Record(entries)
        }
        else -> Value.Unknown
    }

    private fun contextFor(entity: FieldModel?, index: Int, timestamp: Instant): EvaluationContext =
        EvaluationContext(
            now = timestamp,
            instance = index,
            position = positionOf(entity, index),
            subject = if (entity != null) subjectOf(entity, index) else Value.Unknown,
            scope = entity?.scope ?: model.rootScope,
        )

    /** The 1-based position of an entity's instance within its repeat (Spec-6.54). */
    private fun positionOf(entity: FieldModel?, index: Int): Int? {
        if (entity == null) return null
        val repeat = model.enclosingRepeat(entity.path) ?: return null
        val count = state.repeatCount(repeat.key)
        if (count <= 0) return null
        return minOf(index, count - 1) + 1
    }

    private fun subjectOf(entity: FieldModel, index: Int): Value {
        val repeatPath = entity.repeatPath
        if (repeatPath != null) {
            val repeat = model.byKey[repeatPath.joinToString(".")]
            if (repeat != null) return composeRepeatElement(repeat, index)
        }
        return readValue(entity, index)
    }

    /**
     * The value a whole reference path names (Spec-6.20).
     *
     * A path names a field when such a field exists, and the answer is that field's
     * own value — not a member of the value of the entity it starts at. Null means
     * that no path of that name exists.
     */
    private fun resolvePath(path: List<String>, context: EvaluationContext): Value? {
        val entity = model.byKey[path.joinToString(".")]
        if (entity != null) {
            val index = indexFor(entity, context) ?: return Value.Unknown
            return readValue(entity, index)
        }
        val scoped = scopedEntity(path, context)
        if (scoped != null) {
            val index = indexFor(scoped, context) ?: return Value.Unknown
            return readValue(scoped, index)
        }
        val state = model.statesByName[path.firstOrNull() ?: ""]
        if (state != null) return readState(state, path.drop(1), context)
        return null
    }

    private fun resolve(path: List<String>, context: EvaluationContext): Value {
        val entity = model.byKey[path.joinToString(".")]
        if (entity != null) {
            val index = indexFor(entity, context) ?: return Value.Unknown
            return readValue(entity, index)
        }
        val scoped = scopedEntity(path, context)
        if (scoped != null) {
            val index = indexFor(scoped, context) ?: return Value.Unknown
            return readValue(scoped, index)
        }
        val state = model.statesByName[path.firstOrNull() ?: ""]
        if (state != null) return readState(state, path.drop(1), context)
        return Value.Unknown
    }

    /** The entity a reference names in the scope it is written in (Spec-6.20). */
    private fun scopedEntity(path: List<String>, context: EvaluationContext): FieldModel? {
        if (path.isEmpty()) return null
        val declaration = resolveReference(context.scope, path) ?: return null
        return model.byKey[declaration.path.joinToString(".")]
    }

    /** The value a `state` reference yields (Spec-8.5, Spec-8.7). */
    private fun readState(state: StateModel, rest: List<String>, context: EvaluationContext): Value {
        if (!evaluatingStates.add(state.name)) return Value.Unknown
        try {
            if (rest.isEmpty()) {
                val members = linkedMapOf<String, Value>()
                for (member in state.members) members[member.name] = evaluate(member.expression, context)
                return Value.Record(members)
            }
            val member = state.members.firstOrNull { it.name == rest[0] }
            if (member == null || rest.size > 1) return Value.Unknown
            return evaluate(member.expression, context)
        } finally {
            evaluatingStates.remove(state.name)
        }
    }

    /** The element index a path resolves to, or null when it is out of context. */
    private fun indexFor(entity: FieldModel, context: EvaluationContext): Int? {
        val repeat = model.enclosingRepeat(entity.path) ?: return 0
        val count = state.repeatCount(repeat.key)
        if (count <= 0) return null
        return minOf(context.instance, count - 1)
    }

    /** The value an expression sees when it reads a field (Spec-5.8). */
    private fun readValue(entity: FieldModel, index: Int): Value {
        if (entity.kind == EntityKind.REPEAT) {
            // Spec-8.3: an inapplicable entity reads as `inapplicable` in every expression.
            val repeatIndex = if (entity.repeatPath.isNullOrEmpty()) 0 else index
            return if (isApplicable(entity, repeatIndex)) composeRepeat(entity) else Value.Inapplicable
        }

        val runtime = state.get(entity.key, index)
        if (runtime.applicability == Applicability.INAPPLICABLE) return Value.Inapplicable
        if (!enclosingApplicable(entity, index)) return Value.Inapplicable

        return when (runtime.content) {
            Content.VALUE -> runtime.value
            Content.UNPARSED -> Value.Unknown
            Content.FAILED -> Value.Failure
            Content.EMPTY -> {
                if (entity.type is io.trugraph.formscript.ast.ArrayType) return Value.Items(emptyList())
                if (entity.valueExpression != null) return runtime.value
                Value.Unknown
            }
        }
    }

    /** Whether an entity is active: its own state, and every enclosing entity (Spec-5.8). */
    private fun isApplicable(entity: FieldModel, index: Int): Boolean {
        if (state.get(entity.key, index).applicability == Applicability.INAPPLICABLE) return false
        return enclosingApplicable(entity, index)
    }

    private fun composeGroup(entity: FieldModel, index: Int): Value {
        val composed = linkedMapOf<String, Value>()
        for (child in entity.children) composed[child.name] = readValue(child, index)
        return Value.Record(composed)
    }

    private fun composeRepeatElement(repeat: FieldModel, index: Int): Value {
        val composed = linkedMapOf<String, Value>()
        for (child in repeat.children) composed[child.name] = readValue(child, index)
        return Value.Record(composed)
    }

    /** The element set of a repeat (Spec-9.3). */
    private fun composeRepeat(repeat: FieldModel): Value {
        val count = state.repeatCount(repeat.key)
        val elements = mutableListOf<Value>()
        for (index in 0 until count) elements += composeRepeatElement(repeat, index)
        return Value.Items(elements)
    }

    // ---------------------------------------------------------------- output

    /** The output projection of step 7 (Spec-4.35). */
    private fun projectOutput(): Map<String, Any?>? {
        for (entity in model.entities) {
            if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
            val count = instanceCount(entity)
            for (index in 0 until count) {
                val runtime = state.get(entity.key, index)
                if (runtime.content == Content.UNPARSED || runtime.content == Content.FAILED) return null
            }
        }

        val output = linkedMapOf<String, Any?>()
        for (entry in model.output) {
            val key = entry.path.joinToString(".")
            val entity = model.byKey[key] ?: continue
            if (!isApplicable(entity, 0)) continue
            when (entity.kind) {
                EntityKind.REPEAT -> output[key] = serialize(composeRepeat(entity))
                EntityKind.GROUP -> output[key] = serialize(composeGroup(entity, 0))
                else -> {
                    val runtime = state.get(entity.key, 0)
                    if (runtime.content == Content.EMPTY) {
                        output[key] = null
                        continue
                    }
                    output[key] = serialize(runtime.value)
                }
            }
        }
        return output
    }

    /** The JSON form of a value (Spec-4.36, Spec-5.33). */
    private fun serialize(value: Value): Any? = when (value) {
        is Value.Text -> value.value
        is Value.Whole -> io.trugraph.formscript.analysis.BuiltinsImplementation.canonicalDecimal(
            value.value.toBigDecimal(),
        )
        is Value.Fraction -> io.trugraph.formscript.analysis.BuiltinsImplementation.canonicalDecimal(value.value)
        is Value.Flag -> value.value
        is Value.Items -> value.items.map { if (it === Value.Inapplicable) null else serialize(it) }
        is Value.Record -> buildMap {
            for ((key, item) in value.entries) {
                if (item !== Value.Inapplicable) put(key, serialize(item))
            }
        }
        is Value.Moment -> {
            val instant = io.trugraph.formscript.analysis.Calendar.instant(value.text)
            if (instant == null) value.text else io.trugraph.formscript.analysis.Calendar.instantText(instant)
        }
        Value.Unknown -> null
        Value.Inapplicable -> OMITTED
        Value.Failure -> null
    }

    // ---------------------------------------------------------------- form state

    /** The paths of the fields that hold a value (Spec-6.37). */
    private fun filledFields(): List<String> {
        val filled = mutableListOf<String>()
        for (entity in model.entities) {
            if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
            if (!isApplicable(entity, 0)) continue
            if (state.get(entity.key, 0).content == Content.VALUE) filled += entity.key
        }
        return filled
    }

    private fun isActive(path: List<String>): Boolean {
        val entity = model.byKey[path.joinToString(".")] ?: return false
        return state.get(entity.key, 0).applicability == Applicability.APPLICABLE
    }

    private fun shadow(path: List<String>): Value {
        val entity = model.byKey[path.joinToString(".")] ?: return Value.Unknown
        return state.shadowOf(entity.key, 0)
    }

    private fun isOverridden(path: List<String>): Boolean {
        val entity = model.byKey[path.joinToString(".")] ?: return false
        return state.get(entity.key, 0).source == OverrideSource.MANUAL
    }

    // ---------------------------------------------------------------- helpers

    private fun initialize() {
        for (entity in model.entities) {
            if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
            state.resize(entity.key, maxOf(1, instanceCount(entity)))
            val default = entity.defaultExpression ?: continue
            val context = contextFor(entity, 0, options.now())
            val value = evaluate(default, context)
            applyDerivedContent(entity, 0, value)
        }
        // The initial state is the result of a transaction, so every node is dirty.
        val timestamp = options.now()
        currentNow = timestamp
        runTransaction(timestamp, graph.nodes.map { it.id }, emptyList(), emptyList())
    }

    private fun instanceCount(entity: FieldModel): Int {
        val repeat = model.enclosingRepeat(entity.path) ?: return 1
        return state.repeatCount(repeat.key)
    }

    private fun relationOf(key: String): RelationModel? {
        for (relation in model.relations) {
            for (member in relation.equations) {
                if (member.path.joinToString(".") == key) return relation
            }
        }
        return null
    }

    /**
     * The field an assignment names, and the instance it addresses.
     *
     * The path is resolved by key, so a path may name an element of a repeat:
     * the element index is the segment that follows the repeat's own key
     * (Spec-9.5).
     */
    private fun targetOf(path: List<String>): Pair<FieldModel, Int>? {
        val segments = path.filter { it.isNotEmpty() }
        var index = 0
        var key = ""
        var entity: FieldModel? = null
        var position = 0
        while (position < segments.size) {
            val segment = segments[position]
            key = if (key.isEmpty()) segment else "$key.$segment"
            entity = model.byKey[key] ?: return null
            val next = segments.getOrNull(position + 1)
            if (next != null && next.all { it.isDigit() } && entity.kind == EntityKind.REPEAT) {
                index = next.toInt()
                position += 1
            }
            position += 1
        }
        return entity?.let { it to index }
    }

    /** The coercion of an input value to the field's declared type (§5.3). */
    private fun coerceInput(value: Value, type: TypeReference?): Pair<Boolean, Value> {
        if (type == null) return true to value
        return when (type) {
            is io.trugraph.formscript.ast.AnyType -> true to value
            is io.trugraph.formscript.ast.ScalarType -> when (type.name) {
                // Spec-5.34: every string that enters the data plane is normalised to NFC.
                "string" -> if (value is Value.Text) true to Value.Text(java.text.Normalizer.normalize(value.value, java.text.Normalizer.Form.NFC)) else false to value
                "boolean" -> if (value is Value.Flag) true to value else false to value
                "number", "integer" -> {
                    val number = when (value) {
                        is Value.Whole -> value.value.toBigDecimal()
                        is Value.Fraction -> value.value
                        is Value.Text -> {
                            if (!NUMERIC.matches(value.value)) null else value.value.toBigDecimalOrNull()
                        }
                        else -> null
                    }
                    if (number == null) return false to value
                    if (type.name == "integer" && number.stripTrailingZeros().scale() > 0) {
                        return false to value
                    }
                    true to Value.Fraction(number)
                }
                "date" -> if (value is Value.Moment || (value is Value.Text && DATE.matches(value.value))) {
                    true to value
                } else {
                    false to value
                }
                "datetime" -> if (value is Value.Moment || (value is Value.Text && DATETIME.matches(value.value))) {
                    true to value
                } else {
                    false to value
                }
                else -> true to value
            }
            is io.trugraph.formscript.ast.EnumType -> {
                val key = (value as? Value.Text)?.value
                if (key != null && type.options.any { it.key == key }) true to value else false to value
            }
            is io.trugraph.formscript.ast.ArrayType -> if (value is Value.Items) true to value else false to value
            is io.trugraph.formscript.ast.ObjectType -> if (value is Value.Record) true to value else false to value
            else -> true to value
        }
    }

    /** The text an unparsed field retains as its raw input (Spec-5.6). */
    private fun rawText(value: Value): String = when (value) {
        is Value.Text -> value.value
        is Value.Whole -> value.value.toString()
        is Value.Fraction -> io.trugraph.formscript.analysis.BuiltinsImplementation.canonicalDecimal(value.value)
        is Value.Flag -> if (value.value) "true" else "false"
        is Value.Moment -> value.text
        else -> ""
    }

    private fun cloneState(source: RuntimeState): RuntimeState {
        val copy = RuntimeState()
        for (key in source.keys()) {
            val cell = source.cellCount(key)
            for (index in 0 until cell) copy.set(key, index, source.get(key, index))
        }
        for (key in source.repeatKeys()) copy.setRepeatCount(key, source.repeatCount(key))
        for ((relation, member) in source.holderEntries()) copy.setHolder(relation, member)
        return copy
    }

    private companion object {
        /** The marker of a value the output document leaves out. */
        val OMITTED = Any()

        /** The kinds of node that hold the value of an entity. */
        val PRODUCER_KINDS = setOf(NodeKind.VALUE, NodeKind.DERIVED, NodeKind.RELATION)

        /** The shape a number written as text may take (§5.3). */
        val NUMERIC = Regex("^-?\\d+(\\.\\d+)?$")

        val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        val DATETIME = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(Z|[+-]\\d{2}:\\d{2})$")
    }
}

/** Whether a path lies inside another one. */
private fun isUnder(path: List<String>, prefix: List<String>): Boolean {
    if (path.size <= prefix.size) return false
    return prefix.indices.all { path[it] == prefix[it] }
}

/** The content a value gives a field (§5.2). */
private fun contentOf(value: Value): Content = when (value) {
    Value.Unknown, Value.Inapplicable -> Content.EMPTY
    Value.Failure -> Content.FAILED
    is Value.Text -> if (value.value.isEmpty()) Content.EMPTY else Content.VALUE
    is Value.Items -> if (value.items.isEmpty()) Content.EMPTY else Content.VALUE
    is Value.Record -> if (value.entries.isEmpty()) Content.EMPTY else Content.VALUE
    else -> Content.VALUE
}
