package io.trugraph.formscript

import io.trugraph.formscript.engine.Assignment
import io.trugraph.formscript.engine.Engine
import io.trugraph.formscript.engine.EngineOptions
import io.trugraph.formscript.engine.JsonWriter
import io.trugraph.formscript.engine.JournalVerification
import io.trugraph.formscript.engine.RepeatMutation
import io.trugraph.formscript.engine.toJson
import io.trugraph.formscript.engine.verifyJournal
import io.trugraph.formscript.runtime.Value
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The published journal, reproduced by this runtime (Spec-9.16, Spec-9.17).
 *
 * The fixture carries a script of transactions and the journal the first
 * implementation records for it, digests and chain included. A journal is worth
 * keeping only if someone who did not write it can check it, so this runtime
 * records the same script and has to produce the same text: the comparison is
 * byte for byte, because a single different byte in the serialisation is a
 * different hash, and a different hash is a different history.
 */
class JournalTest {
    private fun fixture(): Json.Obj =
        JsonReader.parse(Files.readString(Path.of("fixtures", "journal.json"))) as Json.Obj

    /** A parsed fixture node as the writer's value model, so the two texts are comparable. */
    private fun plain(value: Json): Any? = when (value) {
        is Json.Str -> value.value
        is Json.Num -> value.text.toLongOrNull() ?: value.text.toDouble()
        is Json.Flag -> value.value
        Json.Null -> null
        is Json.Arr -> value.items.map { plain(it) }
        is Json.Obj -> {
            val out = LinkedHashMap<String, Any?>()
            for ((key, item) in value.entries) out[key] = plain(item)
            out
        }
    }

    private fun record(fixture: Json.Obj): io.trugraph.formscript.engine.JournalDocument {
        val document = FormScript.parse(fixture.str("document"))
        var acting: String? = null
        val engine = Engine(
            document,
            EngineOptions(now = { Instant.parse(fixture.str("now")) }, journal = true, actor = { acting }),
        )
        acting = "clerk@example.org"
        engine.applyInput(listOf(Assignment(listOf("name"), Value.Text("Ada"))))
        engine.mutateRepeat(listOf("household"), RepeatMutation.Add)
        acting = null
        engine.applyInput(listOf(Assignment(listOf("household", "0", "member"), Value.Text("Bob"))))
        acting = "clerk@example.org"
        engine.applyInput(listOf(Assignment(listOf("hasNickname"), Value.Flag(true))))
        engine.applyInput(listOf(Assignment(listOf("nickname"), Value.Text("Ada"))))
        engine.applyInput(listOf(Assignment(listOf("hasNickname"), Value.Flag(false))))
        return engine.exportJournal() ?: error("the engine recorded no journal")
    }

    @Test
    fun `the journal is the published fixture, byte for byte`() {
        val fixture = fixture()
        val expected = JsonWriter.write(plain(fixture.field("journal")))
        val actual = JsonWriter.write(record(fixture).toJson())
        assertEquals(expected, actual)
    }

    @Test
    fun `the journal verifies against its own chain`() {
        val verification = verifyJournal(record(fixture()))
        assertTrue(verification is JournalVerification.Ok, "the chain does not verify: $verification")
    }

    @Test
    fun `an entry that was edited after the fact is refused, and the position named`() {
        val journal = record(fixture())
        val edited = journal.copy(
            entries = journal.entries.mapIndexed { index, entry ->
                if (index == 1) entry.copy(actor = "someone-else@example.org") else entry
            },
        )
        val verification = verifyJournal(edited)
        assertTrue(verification is JournalVerification.Broken)
        assertEquals(2, (verification as JournalVerification.Broken).sequence)
    }

    @Test
    fun `a transaction nobody was named for records a null actor`() {
        val journal = record(fixture())
        assertEquals(
            listOf("clerk@example.org", "clerk@example.org", null, "clerk@example.org", "clerk@example.org", "clerk@example.org"),
            journal.entries.map { it.actor },
        )
    }
}
