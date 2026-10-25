package io.trugraph.formscript.analysis

import io.trugraph.formscript.ast.ActionStatement
import io.trugraph.formscript.ast.Attribute
import io.trugraph.formscript.ast.Block
import io.trugraph.formscript.ast.BlockDefinition
import io.trugraph.formscript.ast.BlockKind
import io.trugraph.formscript.ast.Document
import io.trugraph.formscript.ast.RelationStatement
import io.trugraph.formscript.ast.SourceStatement
import io.trugraph.formscript.ast.Statement
import io.trugraph.formscript.ast.TypeReference
import io.trugraph.formscript.lexer.Literal
import java.math.BigDecimal

/** What a declaration is: the kinds of block the specification defines. */
enum class DeclarationKind {
    FIELD,
    GROUP,
    REPEAT,
    SECTION,
    CHOICE,
    STATE,
    STATE_MEMBER,
    PAGE,
    ACTION,
    SOURCE,
    RELATION,
}

/** The declarations visible at one point, and the scope that encloses it (Spec-6.20). */
class Scope(val parent: Scope?) {
    val declarations = linkedMapOf<String, Declaration>()
}

/** A named thing a document introduces. */
class Declaration(
    val name: String,
    val kind: DeclarationKind,
    val path: List<String>,
    val type: TypeReference?,
    val max: Long?,
    val scope: Scope,
)

/** The scopes of a document, and the declarations they hold. */
class ScopeResult(
    val root: Scope,
    val declarations: List<Declaration>,
    val duplicates: List<String>,
    /** The scope in which each block's body is read. */
    val bodyScopes: Map<Statement, Scope>,
)

/** The maximum a repeat may hold when it declares none (Spec-6.46). */
const val DEFAULT_REPEAT_MAX = 100L

/** Collects every declaration of a document into a scope tree. */
fun buildScopes(document: Document): ScopeResult {
    val root = Scope(null)
    val declarations = mutableListOf<Declaration>()
    val duplicates = mutableListOf<String>()
    val bodyScopes = java.util.IdentityHashMap<Statement, Scope>()

    fun declare(scope: Scope, declaration: Declaration) {
        val existing = scope.declarations[declaration.name]
        declarations += declaration
        if (existing == null) {
            scope.declarations[declaration.name] = declaration
            return
        }
        duplicates += declaration.name
        // Spec-8.7: a state name must not shadow a field name.
        if (declaration.kind == DeclarationKind.STATE && existing.kind != DeclarationKind.STATE) return
        scope.declarations[declaration.name] = declaration
    }

    /** A `state` block names its state in the root scope and its members in its own. */
    fun declareState(statement: BlockDefinition) {
        val memberScope = Scope(root)
        bodyScopes[statement] = memberScope
        declare(
            root,
            Declaration(statement.name, DeclarationKind.STATE, listOf(statement.name), null, null, memberScope),
        )
        for (member in statement.body.statements.filterIsInstance<Attribute>()) {
            declare(
                memberScope,
                Declaration(
                    member.name,
                    DeclarationKind.STATE_MEMBER,
                    listOf(statement.name, member.name),
                    null,
                    null,
                    Scope(memberScope),
                ),
            )
        }
    }

    fun visit(block: Block, scope: Scope, prefix: List<String>) {
        for (statement in block.statements) {
            when (statement) {
                is BlockDefinition -> {
                    val kind = declarationKind(statement.kind)
                    if (kind == DeclarationKind.STATE) {
                        declareState(statement)
                        continue
                    }
                    if (!isDataBearing(kind)) {
                        // A section and a page are presentation-only: they introduce no data level.
                        visit(statement.body, scope, prefix)
                        continue
                    }
                    val childScope = Scope(scope)
                    val path = prefix + statement.name
                    declare(
                        scope,
                        Declaration(
                            statement.name,
                            kind,
                            path,
                            declaredType(statement.body),
                            if (kind == DeclarationKind.REPEAT) repeatMax(statement.body) else null,
                            childScope,
                        ),
                    )
                    bodyScopes[statement] = childScope
                    visit(statement.body, childScope, path)
                }
                is ActionStatement -> {
                    val childScope = Scope(scope)
                    declare(
                        scope,
                        Declaration(
                            statement.name,
                            DeclarationKind.ACTION,
                            prefix + statement.name,
                            declaredType(statement.body),
                            null,
                            childScope,
                        ),
                    )
                    bodyScopes[statement] = childScope
                    visit(statement.body, childScope, prefix + statement.name)
                }
                is SourceStatement -> {
                    val childScope = Scope(scope)
                    declare(
                        scope,
                        Declaration(
                            statement.name,
                            DeclarationKind.SOURCE,
                            prefix + statement.name,
                            declaredType(statement.body),
                            null,
                            childScope,
                        ),
                    )
                    bodyScopes[statement] = childScope
                    visit(statement.body, childScope, prefix + statement.name)
                }
                is RelationStatement -> declare(
                    scope,
                    Declaration(
                        statement.name,
                        DeclarationKind.RELATION,
                        prefix + statement.name,
                        null,
                        null,
                        Scope(scope),
                    ),
                )
                else -> Unit
            }
        }
    }

    visit(document.form.body, root, emptyList())
    return ScopeResult(root, declarations, duplicates, bodyScopes)
}

private fun declarationKind(kind: BlockKind): DeclarationKind = when (kind) {
    BlockKind.FIELD -> DeclarationKind.FIELD
    BlockKind.GROUP -> DeclarationKind.GROUP
    BlockKind.REPEAT -> DeclarationKind.REPEAT
    BlockKind.SECTION -> DeclarationKind.SECTION
    BlockKind.CHOICE -> DeclarationKind.CHOICE
    BlockKind.STATE -> DeclarationKind.STATE
    BlockKind.PAGE -> DeclarationKind.PAGE
}

/** Whether a block kind introduces a data level (Spec-7.1, Spec-7.14). */
fun isDataBearing(kind: DeclarationKind): Boolean =
    kind != DeclarationKind.SECTION && kind != DeclarationKind.PAGE && kind != DeclarationKind.STATE

/** Resolves a reference path from a scope, walking outward (Spec-6.20). */
fun resolveReference(scope: Scope, path: List<String>): Declaration? {
    val first = path.firstOrNull() ?: return null
    var current: Scope? = scope
    while (current != null) {
        val declaration = current.declarations[first]
        if (declaration != null) {
            var found: Declaration = declaration
            for (segment in path.drop(1)) {
                val next = found.scope.declarations[segment] ?: return null
                found = next
            }
            return found
        }
        current = current.parent
    }
    return null
}

/** Resolves a reference path, falling back to an object's declared members. */
fun resolvePath(scope: Scope, path: List<String>): Declaration? {
    val head = resolveReference(scope, listOf(path.firstOrNull() ?: return null))
    if (head == null) return null
    if (path.size == 1) return head

    val nested = resolveReference(scope, path)
    if (nested != null) return nested

    val members = (head.type as? io.trugraph.formscript.ast.ObjectType)?.members
    if (members != null && members.any { it.name == path[1] }) return head
    return null
}

/** The type a block declares. */
private fun declaredType(block: Block): TypeReference? =
    block.statements.filterIsInstance<io.trugraph.formscript.ast.TypedAttribute>().firstOrNull()?.type

/** The maximum a repeat declares, or the default. */
private fun repeatMax(block: Block): Long {
    val attribute = block.statements.filterIsInstance<Attribute>().firstOrNull { it.name == "max" }
    val literal = (attribute?.value as? io.trugraph.formscript.ast.LiteralExpression)?.literal
    val value = when (literal) {
        is Literal.Whole -> literal.value.toLong()
        is Literal.Fraction -> literal.value.toLong()
        else -> null
    }
    return value ?: DEFAULT_REPEAT_MAX
}

/** The number an expression denotes, when it is a static number. */
internal fun staticNumber(expression: io.trugraph.formscript.ast.Expression?): BigDecimal? = when (expression) {
    is io.trugraph.formscript.ast.LiteralExpression -> when (val literal = expression.literal) {
        is Literal.Whole -> literal.value.toBigDecimal()
        is Literal.Fraction -> literal.value
        else -> null
    }
    is io.trugraph.formscript.ast.UnaryExpression ->
        if (expression.operator == "-") staticNumber(expression.operand)?.negate() else null
    else -> null
}
