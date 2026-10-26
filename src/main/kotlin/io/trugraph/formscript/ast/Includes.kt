package io.trugraph.formscript.ast

import io.trugraph.formscript.FormScript
import io.trugraph.formscript.FormScriptException

/** A diagnostic the resolution of an include produced. */
data class IncludeDiagnostic(val code: String, val message: String, val path: String?)

/** One include: the document that names the other, and the other. */
data class IncludeEdge(val from: String, val to: String, val prefix: List<String>, val alias: String?)

/** The result of resolving the includes of a document. */
data class IncludeResolution(
    val document: Document,
    val diagnostics: List<IncludeDiagnostic>,
    val edges: List<IncludeEdge> = emptyList(),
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
        val edges = mutableListOf<IncludeEdge>()
        val stack = mutableListOf(path)
        val merged = expandDocument(document, path, resolver, diagnostics, edges, stack, emptyMap())
        return IncludeResolution(merged, diagnostics, edges)
    }

    /**
     * Resolves the document's parameters, then expands the includes it writes.
     *
     * The parameters are resolved first (Spec-4.58), so a value supplied to an
     * included document is a literal by the time that document reads it.
     */
    private fun expandDocument(
        document: Document,
        path: String,
        resolver: SourceResolver,
        diagnostics: MutableList<IncludeDiagnostic>,
        edges: MutableList<IncludeEdge>,
        stack: MutableList<String>,
        supplied: Map<String, Expression>,
    ): Document {
        val parameters = Parameters.collect(document.form)
        val names = Parameters.names(document)
        val values = mutableMapOf<String, Expression>()

        for (parameter in parameters.values) {
            val suppliedValue = supplied[parameter.name]

            if (suppliedValue == null) {
                val declared = parameter.value
                if (declared == null) {
                    diagnostics.add(
                        IncludeDiagnostic(
                            "E-REF-06",
                            "the parameter '${parameter.name}' has no value",
                            parameter.name,
                        ),
                    )
                    continue
                }
                if (!Parameters.isParameterValue(declared)) {
                    diagnostics.add(
                        IncludeDiagnostic(
                            "E-REF-08",
                            "the value of the parameter '${parameter.name}' is not a literal",
                            parameter.name,
                        ),
                    )
                    continue
                }
            }

            if (names.contains(parameter.name)) {
                diagnostics.add(
                    IncludeDiagnostic(
                        "E-REF-07",
                        "'${parameter.name}' is the name of a parameter and of another declaration",
                        parameter.name,
                    ),
                )
                continue
            }

            values[parameter.name] = suppliedValue ?: parameter.value!!
        }

        val leading = document.topLevel.filterIsInstance<IncludeDirective>()
            .map { directive -> substituteDirective(directive, values) }
            .flatMap { expand(it, path, resolver, diagnostics, edges, stack, emptyList()) }

        val body = expandBlock(
            Block(Parameters.substitute(document.form.body.statements, values)),
            path,
            resolver,
            diagnostics,
            edges,
            stack,
            emptyList(),
        )

        return document.copy(
            topLevel = document.topLevel.filter { it !is IncludeDirective },
            form = document.form.copy(body = body),
        )
    }

    /** Rewrites the values an include supplies (Spec-4.58). */
    private fun substituteDirective(
        directive: IncludeDirective,
        values: Map<String, Expression>,
    ): IncludeDirective = directive.copy(
        arguments = directive.arguments.map { argument ->
            argument.copy(value = substituteValue(argument.value, values))
        },
    )

    private fun substituteValue(expression: Expression, values: Map<String, Expression>): Expression {
        val name = (expression as? ReferenceExpression)?.path?.singleOrNull()
        return if (name != null) values[name] ?: expression else expression
    }

    /**
     * Expands the includes written inside a block, at any depth.
     *
     * The prefix is the data path of the scope the block sits in: an include
     * merges its module at the level of the statement that names it, so the
     * module's own paths keep their names under that prefix.
     */
    private fun expandBlock(
        block: Block,
        path: String,
        resolver: SourceResolver,
        diagnostics: MutableList<IncludeDiagnostic>,
        edges: MutableList<IncludeEdge>,
        stack: MutableList<String>,
        prefix: List<String>,
    ): Block = Block(
        expandStatements(block.statements, path, resolver, diagnostics, edges, stack, prefix),
    )

    private fun expandStatements(
        statements: List<Statement>,
        path: String,
        resolver: SourceResolver,
        diagnostics: MutableList<IncludeDiagnostic>,
        edges: MutableList<IncludeEdge>,
        stack: MutableList<String>,
        prefix: List<String>,
    ): List<Statement> {
        val expanded = mutableListOf<Statement>()
        for (statement in statements) {
            val directive = (statement as? DirectiveStatement)?.directive
            if (directive is IncludeDirective) {
                expanded.addAll(
                    expand(directive, path, resolver, diagnostics, edges, stack, prefix),
                )
                continue
            }
            when (statement) {
                is BlockDefinition -> expanded.add(
                    statement.copy(
                        body = expandBlock(
                            statement.body, path, resolver, diagnostics, edges, stack,
                            childPrefix(statement, prefix),
                        ),
                    ),
                )

                is ActionStatement -> expanded.add(
                    statement.copy(
                        body = expandBlock(
                            statement.body, path, resolver, diagnostics, edges, stack,
                            prefix + statement.name,
                        ),
                    ),
                )

                is SourceStatement -> expanded.add(
                    statement.copy(
                        body = expandBlock(
                            statement.body, path, resolver, diagnostics, edges, stack,
                            prefix + statement.name,
                        ),
                    ),
                )

                is MatchStatement -> expanded.add(
                    statement.copy(
                        arms = statement.arms.map { arm ->
                            arm.copy(
                                body = when (val body = arm.body) {
                                    is BlockBody -> body.copy(
                                        block = expandBlock(
                                            body.block, path, resolver, diagnostics, edges, stack,
                                            prefix,
                                        ),
                                    )

                                    is SingleStatement -> body
                                },
                            )
                        },
                    ),
                )

                else -> expanded.add(statement)
            }
        }
        return expanded
    }

    /**
     * The data path a block's body sits at.
     *
     * A `section` and a `page` introduce no data level (Spec-7.14), so their
     * contents keep the path of the scope around them.
     */
    private fun childPrefix(statement: BlockDefinition, prefix: List<String>): List<String> =
        when (statement.kind) {
            BlockKind.SECTION, BlockKind.PAGE -> prefix
            BlockKind.STATE -> listOf(statement.name)
            else -> prefix + statement.name
        }

    private fun expand(
        directive: IncludeDirective,
        from: String,
        resolver: SourceResolver,
        diagnostics: MutableList<IncludeDiagnostic>,
        edges: MutableList<IncludeEdge>,
        stack: MutableList<String>,
        prefix: List<String>,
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

        val parameters = Parameters.collect(included.form)
        val supplied = mutableMapOf<String, Expression>()
        for (argument in directive.arguments) {
            if (!parameters.containsKey(argument.name)) {
                diagnostics.add(
                    IncludeDiagnostic(
                        "E-REF-05",
                        "the module declares no parameter named '${argument.name}'",
                        argument.name,
                    ),
                )
                continue
            }
            if (!Parameters.isParameterValue(argument.value)) {
                diagnostics.add(
                    IncludeDiagnostic(
                        "E-REF-08",
                        "the value of the parameter '${argument.name}' is not a literal",
                        argument.name,
                    ),
                )
                continue
            }
            supplied[argument.name] = argument.value
        }

        stack.add(target)
        edges.add(IncludeEdge(from, target, prefix, directive.alias))
        val expanded = expandDocument(included, target, resolver, diagnostics, edges, stack, supplied)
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
