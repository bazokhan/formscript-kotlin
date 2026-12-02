package io.trugraph.formscript

import io.trugraph.formscript.runtime.Value
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest

data class ManifestFile(val path: String, val bytes: Long, val sha256: String)

data class Manifest(
    val specRevision: Int,
    val specSha256: String,
    val files: List<ManifestFile>,
)

data class RejectRow(val input: String, val code: String, val note: String?)

data class Binding(val name: String, val value: String)

sealed interface Expected {
    val kind: String

    data class Value(override val kind: String, val literal: String, val resultType: String?) : Expected

    data class CompileError(override val kind: String, val code: String) : Expected

    /** The error value of §6.1. */
    data class ErrorValue(override val kind: String) : Expected

    /** A row that makes a point about the language rather than about a value. */
    data class Note(override val kind: String, val text: String) : Expected
}

data class EvaluationRow(
    val expression: String,
    val bindings: List<Binding>,
    val emptyCollection: Boolean,
    val position: Int?,
    val expected: Expected,
)

data class ConformanceRows(
    val specRevision: Int,
    val mustParse: List<String>,
    val mustReject: List<RejectRow>,
    val evaluation: List<EvaluationRow>,
    val mustCompile: List<String>,
    val flagship: String,
)

/**
 * A §18.7 row: a case, what it expects, and the documents it names.
 *
 * An include names a file, and the file has to exist for the row to mean
 * anything, so these rows are directories of documents rather than documents.
 */
data class IncludeCase(
    val name: String,
    /** `output-key`, `output-document` or `rejected`. */
    val expectation: String,
    val path: String?,
    val json: String?,
    val code: String?,
    /** The documents of the case, keyed by their path below the fixture root. */
    val files: Map<String, String>,
)

data class CorpusDocument(
    val corpus: String,
    val id: String,
    val title: String,
    val path: String,
    val sha256: String,
    /** The output document of the empty run, or null when none may be produced. */
    val output: Map<String, Json>?,
    /** The validity judgement of the empty run. */
    val validity: CorpusValidity?,
    /** The filled run: every field answered. */
    val filled: CorpusFilled?,
)

/** An assignment of the filled run. */
data class CorpusAssignment(val path: List<String>, val value: Json)

/** The filled run of a converted form: the assignments, and the output they produce. */
data class CorpusFilled(
    val assignments: List<CorpusAssignment>,
    val output: Map<String, Json>?,
    /** The validity judgement of the filled run. */
    val validity: CorpusValidity?,
)

/**
 * The validity judgement of a run.
 *
 * Spec-15.6 asks two runtimes to agree on the validity states as well as on the
 * output. The values are the specification's own (Spec-5.2): `valid`, `invalid`,
 * `pending` and `not_applicable`.
 */
data class CorpusValidity(
    val valid: Boolean,
    val submittable: Boolean,
    val firstFailing: List<String>?,
    val fields: List<CorpusFieldValidity>,
)

/** The judgement of one field. */
data class CorpusFieldValidity(
    val path: List<String>,
    val validity: String,
    val violations: List<CorpusViolation>,
)

/** A violation, by the code the specification names, and by the severity it carries. */
data class CorpusViolation(val code: String, val kind: String, val severity: String)

/** An error the first implementation reports for a converted form. */
data class CorpusError(val code: String, val severity: String)

/** An assignment of an oracle run. */
data class OracleAssignment(val path: List<String>, val value: Json)

/** The elements an oracle run adds to a repeat before it assigns anything. */
data class OracleRepeat(val path: List<String>, val count: Int)

/** The state of one field, on the three stored axes and the value read (Spec-5.2). */
data class OracleField(
    val path: String,
    val content: String,
    val applicability: String,
    val touched: Boolean,
    val value: Json?,
)

/** The validity judgement of the form as a whole (Spec-10.13). */
data class OracleValidity(
    val valid: Boolean,
    val submittable: Boolean,
    val firstFailing: String?,
    val invalid: List<String>,
    val pending: List<String>,
)

/**
 * The state of a source, as the host resolved it (Spec-11.7).
 *
 * A source is resolved by the host, not by the document, so the oracle says
 * what the host said: the status of each source, and the value it yielded.
 */
data class OracleSource(val status: String, val value: Value?)

/**
 * One run of an oracle document: the assignments, and the four surfaces they produce.
 *
 * The expected values are the ones the specification gives, read out of the specification
 * before any implementation was run: the field values, the validity states, the
 * validation error codes, and the output document (Spec-15.6).
 */
data class OracleRun(
    val name: String,
    val assignments: List<OracleAssignment>,
    val repeats: List<OracleRepeat>,
    val fields: List<OracleField>,
    val validity: OracleValidity,
    val codes: List<String>,
    val deferred: List<String>,
    val diagnostics: List<String>,
    val sources: Map<String, OracleSource>,
    val output: Json?,
    val rule: String,
)

/** A document of the oracle: the form, and the outputs the specification gives for it. */
data class OracleDocument(
    val id: String,
    val corpus: String,
    val path: String,
    val sha256: String,
    val source: String,
    val runs: List<OracleRun>,
)

/** A converted form of the corpus, with the errors the first implementation reports. */
data class CorpusFormDocument(
    val corpus: String,
    val id: String,
    val title: String,
    val sha256: String,
    val source: String,
    val errors: List<CorpusError>,
)

/** The oracle: the revision of the specification it was written against, and its documents. */
data class Oracle(
    val revision: Int,
    /** The instant every run is evaluated at, so a computed value can be pinned. */
    val now: String,
    val documents: List<OracleDocument>,
)

data class FixtureSet(
    val directory: Path,
    val manifest: Manifest,
    val conformance: ConformanceRows,
    val corpus: List<CorpusDocument>,
    val corpusForms: List<CorpusFormDocument>,
    val oracle: List<OracleDocument>,
    /** The cross-runtime scenarios: warnings that fail and choice sets a source resolved. */
    val scenarios: List<OracleDocument>,
    val oracleRevision: Int,
    /** The instant every oracle run is evaluated at. */
    val oracleNow: String,
    /** The §18.7 rows: the cases that need more than one document. */
    val includes: List<IncludeCase>,
    val specFile: Path?,
)

/**
 * The fixtures the runtime is judged by, read from the pinned revision of the
 * specification's repository.
 *
 * Every file is checked against the SHA-256 the manifest carries, so a runtime can
 * never quietly run against a different revision than it claims.
 */
object Fixtures {

    fun directory(): Path {
        System.getProperty("formscript.fixtures.dir")?.let { return Paths.get(it) }
        System.getenv("FORMSCRIPT_FIXTURES_DIR")?.let { return Paths.get(it) }
        val local = Paths.get("fixtures")
        if (Files.isDirectory(local)) return local
        val sibling = Paths.get("..", "formscript", "fixtures")
        if (Files.isDirectory(sibling)) return sibling
        return local
    }

    fun specFile(): Path? {
        System.getProperty("formscript.spec.file")?.let { return Paths.get(it) }
        System.getenv("FORMSCRIPT_SPEC_FILE")?.let { return Paths.get(it) }
        val local = Paths.get("FormScript-Language-Specification.md")
        if (Files.isRegularFile(local)) return local
        val sibling = Paths.get("..", "formscript", "FormScript-Language-Specification.md")
        return if (Files.isRegularFile(sibling)) sibling else null
    }

    fun load(): FixtureSet {
        val directory = directory()
        val manifest = readManifest(directory.resolve("manifest.json"))
        verify(directory, manifest)
        val oracle = readOracle(directory.resolve("spec-oracle.json"))
        return FixtureSet(
            directory = directory,
            manifest = manifest,
            conformance = readConformance(directory.resolve("conformance.json")),
            corpus = readCorpus(directory.resolve("corpus.json")),
            corpusForms = readCorpusForms(directory.resolve("corpus-forms.json")),
            oracle = oracle.documents,
            scenarios = readOracle(directory.resolve("scenarios.json")).documents,
            oracleRevision = oracle.revision,
            oracleNow = oracle.now,
            includes = readIncludes(directory.resolve("includes.json")),
            specFile = specFile(),
        )
    }

    /** Reads the §18.7 rows: the cases, and the documents each of them names. */
    private fun readIncludes(path: Path): List<IncludeCase> {
        if (!Files.isRegularFile(path)) return emptyList()
        val json = JsonReader.parse(Files.readString(path)) as Json.Obj
        return json.arr("cases").map { entry ->
            val expectation = entry.field("expectation")
            IncludeCase(
                name = entry.str("name"),
                expectation = expectation.str("kind"),
                path = expectation.strOrNull("path"),
                json = expectation.strOrNull("json"),
                code = expectation.strOrNull("code"),
                files = (entry.field("files") as Json.Obj).entries
                    .mapValues { (_, value) -> (value as Json.Str).value },
            )
        }
    }

    private fun readManifest(path: Path): Manifest {
        val json = JsonReader.parse(Files.readString(path)) as Json.Obj
        return Manifest(
            specRevision = json.int("specRevision"),
            specSha256 = json.str("specSha256"),
            files = json.arr("files").map { file ->
                ManifestFile(file.str("path"), file.int("bytes").toLong(), file.str("sha256"))
            },
        )
    }

    private fun verify(directory: Path, manifest: Manifest) {
        for (file in manifest.files) {
            val path = directory.resolve(file.path.substringAfterLast('/'))
            val actual = path.takeIf { Files.isRegularFile(it) }
                ?: error("the fixture `${file.path}` is missing from ${directory}")
            val bytes = Files.readAllBytes(actual)
            if (bytes.size.toLong() != file.bytes) {
                error("the fixture `${file.path}` is ${bytes.size} bytes, but the manifest says ${file.bytes}")
            }
            val digest = sha256(bytes)
            if (digest != file.sha256) {
                error("the fixture `${file.path}` has the SHA-256 $digest, but the manifest says ${file.sha256}")
            }
        }
    }

    private fun readConformance(path: Path): ConformanceRows {
        val json = JsonReader.parse(Files.readString(path)) as Json.Obj
        return ConformanceRows(
            specRevision = json.int("specRevision"),
            mustParse = json.arr("mustParse").map { it.str("source") },
            mustReject = json.arr("mustReject").map { row ->
                RejectRow(row.str("input"), row.str("code"), row.strOrNull("note"))
            },
            evaluation = json.arr("evaluation").map { row ->
                EvaluationRow(
                    expression = row.str("expression"),
                    bindings = row.arr("bindings").map { Binding(it.str("name"), it.str("value")) },
                    emptyCollection = row.bool("emptyCollection"),
                    position = row.intOrNull("position"),
                    expected = when (val kind = row.field("expected").str("kind")) {
                        "value" -> {
                            val expected = row.field("expected")
                            Expected.Value(kind, expected.str("literal"), expected.strOrNull("resultType"))
                        }
                        "compile-error" -> Expected.CompileError(kind, row.field("expected").str("code"))
                        "error-value" -> Expected.ErrorValue(kind)
                        "note" -> Expected.Note(kind, row.field("expected").str("text"))
                        else -> error("the expected kind `$kind` is not one this runtime knows")
                    },
                )
            },
            mustCompile = json.arr("mustCompile").map { it.str("source") },
            flagship = json.str("flagship"),
        )
    }

    private fun readCorpus(path: Path): List<CorpusDocument> {
        val json = JsonReader.parse(Files.readString(path)) as Json.Obj
        return json.arr("documents").map { document ->
            CorpusDocument(
                corpus = document.str("corpus"),
                id = document.str("id"),
                title = document.str("title"),
                path = document.str("path"),
                sha256 = document.str("sha256"),
                output = (document.fieldOrNull("output") as? Json.Obj)?.entries,
                validity = readValidity(document.fieldOrNull("validity")),
                filled = readFilled(document.fieldOrNull("filled")),
            )
        }
    }

    private fun readFilled(json: Json?): CorpusFilled? {
        val filled = json as? Json.Obj ?: return null
        return CorpusFilled(
            assignments = filled.arr("assignments").map { assignment ->
                CorpusAssignment(
                    path = assignment.arr("path").map { (it as Json.Str).value },
                    value = assignment.field("value"),
                )
            },
            output = (filled.fieldOrNull("output") as? Json.Obj)?.entries,
            validity = readValidity(filled.fieldOrNull("validity")),
        )
    }

    /** The validity judgement of a run: the form's, and every field's. */
    private fun readValidity(json: Json?): CorpusValidity? {
        val validity = json as? Json.Obj ?: return null
        return CorpusValidity(
            valid = validity.bool("valid"),
            submittable = validity.bool("submittable"),
            firstFailing = (validity.fieldOrNull("firstFailing") as? Json.Arr)?.items
                ?.map { (it as Json.Str).value },
            fields = validity.arr("fields").map { field ->
                CorpusFieldValidity(
                    path = field.arr("path").map { (it as Json.Str).value },
                    validity = field.str("validity"),
                    violations = field.arr("violations").map { violation ->
                        CorpusViolation(
                            violation.str("code"),
                            violation.str("kind"),
                            violation.str("severity"),
                        )
                    },
                )
            },
        )
    }

    private fun readOracle(path: Path): Oracle {
        val json = JsonReader.parse(Files.readString(path)) as Json.Obj
        return Oracle(
            revision = json.int("specRevision"),
            now = json.str("now"),
            documents = json.arr("documents").map { document ->
                OracleDocument(
                    id = document.str("id"),
                    corpus = document.str("corpus"),
                    path = document.str("path"),
                    sha256 = document.str("sha256"),
                    source = document.str("source"),
                    runs = document.arr("runs").map { run ->
                        OracleRun(
                            name = run.str("name"),
                            assignments = run.arr("assignments").map { assignment ->
                                OracleAssignment(
                                    path = assignment.arr("path").map { (it as Json.Str).value },
                                    value = assignment.field("value"),
                                )
                            },
                            repeats = (run.fieldOrNull("repeats") as? Json.Arr)?.items.orEmpty().map { repeat ->
                                OracleRepeat(
                                    path = repeat.arr("path").map { (it as Json.Str).value },
                                    count = repeat.int("count"),
                                )
                            },
                            fields = run.arr("fields").map { field ->
                                OracleField(
                                    path = field.str("path"),
                                    content = field.str("content"),
                                    applicability = field.str("applicability"),
                                    touched = field.bool("touched"),
                                    value = field.fieldOrNull("value"),
                                )
                            },
                            validity = readOracleValidity(run.fieldOrNull("validity")),
                            codes = run.arr("codes").map { (it as Json.Str).value },
                            deferred = run.arr("deferred").map { (it as Json.Str).value },
                            diagnostics = run.arr("diagnostics").map { (it as Json.Str).value },
                            sources = readOracleSources(run.fieldOrNull("sources")),
                            output = run.fieldOrNull("output"),
                            rule = run.str("rule"),
                        )
                    },
                )
            },
        )
    }

    /** The validity judgement of an oracle run. */
    private fun readOracleValidity(json: Json?): OracleValidity {
        val validity = json as? Json.Obj ?: error("an oracle run states no validity judgement")
        return OracleValidity(
            valid = validity.bool("valid"),
            submittable = validity.bool("submittable"),
            firstFailing = validity.strOrNull("firstFailing"),
            invalid = validity.arr("invalid").map { (it as Json.Str).value },
            pending = validity.arr("pending").map { (it as Json.Str).value },
        )
    }

    /** The state of the sources a run's host resolved, by name (Spec-11.7). */
    private fun readOracleSources(json: Json?): Map<String, OracleSource> {
        val sources = json as? Json.Obj ?: return emptyMap()
        return sources.entries.mapValues { (_, source) ->
            val entry = source as Json.Obj
            OracleSource(
                status = entry.str("status"),
                value = entry.fieldOrNull("value")?.toValue(),
            )
        }
    }

    private fun readCorpusForms(path: Path): List<CorpusFormDocument> {
        val json = JsonReader.parse(Files.readString(path)) as Json.Obj
        return json.arr("documents").map { document ->
            CorpusFormDocument(
                corpus = document.str("corpus"),
                id = document.str("id"),
                title = document.str("title"),
                sha256 = document.str("sha256"),
                source = document.str("source"),
                errors = document.arr("errors").map { error ->
                    CorpusError(error.str("code"), error.str("severity"))
                },
            )
        }
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/** The data-plane value a JSON value denotes (Spec-5.2). */
private fun Json.toValue(): Value = when (this) {
    is Json.Str -> Value.Text(value)
    is Json.Num -> Value.Fraction(java.math.BigDecimal(text))
    is Json.Flag -> Value.Flag(value)
    is Json.Null -> Value.Unknown
    is Json.Arr -> Value.Items(items.map { it.toValue() })
    is Json.Obj -> Value.Record(entries.mapValues { (_, entry) -> entry.toValue() })
}
