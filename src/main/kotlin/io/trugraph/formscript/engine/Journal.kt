package io.trugraph.formscript.engine

import java.security.MessageDigest

/**
 * The transaction journal: who changed what, in which order, and what the form
 * looked like before and after (Spec-9.16).
 *
 * A snapshot records state; a journal records history. The journal is a chain:
 * every entry carries the hash of the entry before it, and its own hash over
 * everything it says, so removing or rewriting an entry breaks the chain and
 * [verifyJournal] names the first entry that does not add up.
 *
 * The engine never invents an actor. When the host names none, the entry says
 * `null` and the journal is still true: it records that nobody was named.
 */

/** What produced the transaction a journal entry describes. */
enum class JournalOperation(val text: String) {
    INPUT("input"),
    REPEAT("repeat"),
    SUBMIT("submit"),
    RESTORE("restore"),
}

/** One value the host applied, with the path it was applied to. */
data class JournalAssignment(val path: String, val value: Any?)

/** One entry of the chain. */
data class JournalEntry(
    /** 1 for the first entry of the journal, then 2, 3, ... */
    val sequence: Int,
    val operation: JournalOperation,
    /** The actor the host named for this transaction, or `null` when it named none. */
    val actor: String?,
    /** The transaction timestamp, fixed for the transaction (Spec-9.8). */
    val at: String,
    val assignments: List<JournalAssignment>,
    /** What a structural change did, for a repeat operation. */
    val detail: String?,
    /** The state nodes the transaction reports as changed. */
    val changed: List<String>,
    /** The digest of the form before the transaction. */
    val before: String,
    /** The digest of the form after the transaction. */
    val after: String,
    /** The hash of the entry before this one; `null` for the first entry. */
    val previous: String?,
    /** The hash of this entry over everything above. */
    val hash: String,
)

/** The journal as a document a host can store, export or hand to an auditor. */
data class JournalDocument(
    val version: String,
    val profile: String,
    /** The digest of the form the journal starts from. */
    val initial: String,
    val entries: List<JournalEntry>,
)

/** What the engine needs to know about a transaction to journal it. */
data class JournalRecord(
    val operation: JournalOperation,
    val assignments: List<JournalAssignment>,
    val detail: String?,
)

/** Everything an entry says except the fields the journal itself derives. */
data class JournalAppend(
    val operation: JournalOperation,
    val actor: String?,
    val at: String,
    val assignments: List<JournalAssignment>,
    val detail: String?,
    val changed: List<String>,
    val after: String,
)

/** The SHA-256 of a string's UTF-8 bytes, as lower-case hex. */
fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val out = StringBuilder(digest.size * 2)
    for (byte in digest) out.append((byte.toInt() and 0xFF).toString(16).padStart(2, '0'))
    return out.toString()
}

/**
 * The state document of a snapshot, in the form the digest is taken over.
 *
 * Field order, key order and the form of every value are part of the contract:
 * two runtimes that serialise the same state differently produce two digests for
 * one state, and the journals can never be compared.
 */
fun snapshotDocument(snapshot: FormSnapshot): Map<String, Any?> = linkedMapOf(
    "version" to snapshot.version,
    "profile" to snapshot.profile,
    "page" to snapshot.page,
    "fields" to snapshot.fields.map { field ->
        linkedMapOf(
            "path" to field.path,
            "index" to field.index,
            "content" to field.content.name.lowercase(),
            "touched" to field.touched,
            "applicability" to field.applicability.name.lowercase(),
            "source" to field.source.name.lowercase(),
            "value" to serialisedValue(field.value),
        )
    },
    "relations" to snapshot.relations.map { linkedMapOf("name" to it.name, "held" to it.held) },
    "repeats" to snapshot.repeats.map { linkedMapOf("path" to it.path, "count" to it.count) },
)

/** The digest of a state document: the same state always digests the same way. */
fun stateDigest(snapshot: FormSnapshot): String = sha256Hex(JsonWriter.write(snapshotDocument(snapshot)))

private fun entryHash(entry: JournalEntry): String = sha256Hex(
    JsonWriter.write(
        listOf(
            entry.sequence,
            entry.operation.text,
            entry.actor,
            entry.at,
            entry.assignments.map { linkedMapOf("path" to it.path, "value" to serialisedValue(it.value)) },
            entry.detail,
            entry.changed,
            entry.before,
            entry.after,
            entry.previous,
        ),
    ),
)

/** Appends entries to a chain, deriving the fields an entry cannot know itself. */
class TransactionJournal(
    private val version: String,
    private val profile: String,
    /** The digest of the form the journal starts from. */
    val initial: String,
) {
    private val list = mutableListOf<JournalEntry>()

    val entries: List<JournalEntry> get() = list

    /** The digest of the state the next entry starts from. */
    val digest: String get() = list.lastOrNull()?.after ?: initial

    fun append(append: JournalAppend): JournalEntry {
        val last = list.lastOrNull()
        val withoutHash = JournalEntry(
            sequence = list.size + 1,
            operation = append.operation,
            actor = append.actor,
            at = append.at,
            assignments = append.assignments,
            detail = append.detail,
            changed = append.changed,
            before = digest,
            after = append.after,
            previous = last?.hash,
            hash = "",
        )
        val entry = withoutHash.copy(hash = entryHash(withoutHash))
        list += entry
        return entry
    }

    fun export(): JournalDocument = JournalDocument(version, profile, initial, list.toList())
}

/**
 * The journal document in the form it is written and hashed in.
 *
 * One place for the shape, so a reader that compares a journal with a published
 * fixture and a verifier that hashes an entry cannot disagree about it.
 */
fun JournalDocument.toJson(): Map<String, Any?> = linkedMapOf(
    "version" to version,
    "profile" to profile,
    "initial" to initial,
    "entries" to entries.map { entry ->
        linkedMapOf(
            "sequence" to entry.sequence,
            "operation" to entry.operation.text,
            "actor" to entry.actor,
            "at" to entry.at,
            "assignments" to entry.assignments.map { linkedMapOf("path" to it.path, "value" to serialisedValue(it.value)) },
            "detail" to entry.detail,
            "changed" to entry.changed,
            "before" to entry.before,
            "after" to entry.after,
            "previous" to entry.previous,
            "hash" to entry.hash,
        )
    },
)

/** The result of checking a journal against its own chain. */
sealed interface JournalVerification {
    data class Ok(val entries: List<JournalEntry>) : JournalVerification

    data class Broken(val reason: String, val sequence: Int) : JournalVerification
}

/**
 * Checks a journal document against its own chain.
 *
 * Every entry is checked against what the entry before it left behind, so a
 * journal that was edited after the fact is refused at the first entry that does
 * not add up, and the position is reported rather than only the fact.
 */
fun verifyJournal(document: JournalDocument): JournalVerification {
    var expected = document.initial
    var previous: String? = null
    for ((index, entry) in document.entries.withIndex()) {
        val position = index + 1
        if (entry.sequence != position) {
            return JournalVerification.Broken("the sequence number does not match its position", position)
        }
        if (entry.previous != previous) {
            return JournalVerification.Broken("the entry does not chain to the entry before it", position)
        }
        if (entry.before != expected) {
            return JournalVerification.Broken(
                "the state before the entry is not the state the previous entry left",
                position,
            )
        }
        if (entryHash(entry) != entry.hash) {
            return JournalVerification.Broken("the entry does not hash to the hash it carries", position)
        }
        expected = entry.after
        previous = entry.hash
    }
    return JournalVerification.Ok(document.entries)
}
