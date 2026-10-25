package io.trugraph.formscript.ast

import io.trugraph.formscript.FormScript
import io.trugraph.formscript.FormScriptException

/** A diagnostic the resolution of an include produced. */
data class IncludeDiagnostic(val code: String, val message: String, val path: String?)

/** The result of resolving the includes of a document. */
data class IncludeResolution(
    val document: Document,
    val diagnostics: List<IncludeDiagnostic>,
)

/** Reads the documents an include names. */
interface SourceResolver {
    /**
     * The canonical path of the file `target` names, as the document at `from`
     * sees it. The same file must always produce the same canonical path: a
     * cycle is detected on the canonical path.
     */
    fun resolve(from: String, target: String): String

    /** The source at a canonical path, or null when it cannot be read. */
    fun read(path: String): String?
}

/**
 * The merge of the included documents into the document that names them (§4.15).
 *
 * The merge is a transformation of the tree, not of the text: the statements of
 * an included document become statements of the including form, and an alias
 * becomes a group around them. Everything downstream reads the tree, so a
 * module that is merged is a module the runtime understands like any other
 * part of the form.
 */
object Includes {

    /** The entity blocks an included document may contribute (Spec-4.51). */
    private val MERGEABLE = setOf(
        BlockKind.FIELD,
        BlockKind.GROUP,
        BlockKind.REPEAT,
        BlockKind.SECTION,
        BlockKind.CHOICE,
        BlockKind.PAGE,
    )

    /**
     * Merges every included document into the document that names it.
     *
     * The path is the canonical path of the document being resolved; its
     * includes resolve relative to it.
     */
    fun resolve(document: Document, path: String, resolver: SourceResolver): IncludeResolution {
        val diagnostics = mutableListOf<IncludeDiagnostic>()
        val stack = mutableListOf(path)
        val merged = expandDocument(document, path, resolver, diagnostics, stack)
        return IncludeResolution(merged, diagnostics)
    }

    private fun expandDocument(
        document: Document,
        path: String,
        resolver: SourceResolver,
        diagnostics: MutableList<IncludeDiagnostic>,
        stack: MutableList<String>,
    ): Document {
        val leading = document.topLevel.filterIsInstance<IncludeDirective>()
            .flatMap { expand(it, path, resolver, diagnostics, stack) }
        val rest = document.form.body.statements.flatMap { statement ->
            val directive = (statement as? DirectiveStatement)?.directive
            if (directive is IncludeDirective) {
                expand(directive, path, resolver, diagnostics, stack)
            } else {
                listOf(statement)
            }
        }
        return document.copy(
            topLevel = document.topLevel.filter { it !is IncludeDirective },
            form = document.form.copy(body = Block(leading + rest)),
        )
    }

    private fun expand(
        directive: IncludeDirective,
        from: String,
        resolver: SourceResolver,
        diagnostics: MutableList<IncludeDiagnostic>,
        stack: MutableList<String>,
    ): List<Statement> {
        val target = resolver.resolve(from, directive.path)

        if (stack.contains(target)) {
            val cycle = stack.drop(stack.indexOf(target)) + target
            val path = cycle.joinToString(" → ")
            diagnostics.add(IncludeDiagnostic("E-REF-04", "include cycle: $path", path))
            return emptyList()
        }

        val source = resolver.read(target)
        if (source == null) {
            diagnostics.add(
                IncludeDiagnostic("E-REF-03", "include target not found: ${directive.path}", directive.path),
            )
            return emptyList()
        }

        val included = try {
            FormScript.parse(source)
        } catch (failure: FormScriptException) {
            diagnostics.add(IncludeDiagnostic(failure.code, failure.detail, directive.path))
            return emptyList()
        }

        stack.add(target)
        val expanded = expandDocument(included, target, resolver, diagnostics, stack)
        stack.removeAt(stack.size - 1)

        val ordered = mutableListOf<Statement>()
        val entities = mutableListOf<Statement>()
        val texts = mutableListOf<Statement>()
        for (statement in expanded.form.body.statements) {
            when {
                statement is TextStatement -> {
                    ordered.add(statement)
                    texts.add(statement)
                }

                statement is BlockDefinition && MERGEABLE.contains(statement.kind) -> {
                    ordered.add(statement)
                    entities.add(statement)
                }

                else -> diagnostics.add(
                    IncludeDiagnostic(
                        "E-BLOCK-01",
                        "a '${describe(statement)}' block cannot be merged from an included document",
                        null,
                    ),
                )
            }
        }

        val alias = directive.alias ?: return ordered
        val group = BlockDefinition(BlockKind.GROUP, alias, Block(entities))
        return listOf(group) + texts
    }

    /** The block form of a statement, for the message of `E-BLOCK-01`. */
    private fun describe(statement: Statement): String = when (statement) {
        is BlockDefinition -> statement.kind.name.lowercase()
        is TextStatement -> "text"
        is ValidateStatement -> "validate"
        is OutputStatement -> "output"
        is RelationStatement -> "relation"
        is ActionStatement -> "action"
        is SourceStatement -> "source"
        else -> "statement"
    }
}
