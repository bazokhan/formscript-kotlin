package io.trugraph.formscript.engine

import io.trugraph.formscript.analysis.Declaration
import io.trugraph.formscript.analysis.DeclarationKind
import io.trugraph.formscript.analysis.Scope
import io.trugraph.formscript.analysis.buildScopes
import io.trugraph.formscript.analysis.isDataBearing
import io.trugraph.formscript.ast.Attribute
import io.trugraph.formscript.ast.Block
import io.trugraph.formscript.ast.BlockDefinition
import io.trugraph.formscript.ast.BlockKind
import io.trugraph.formscript.ast.ComputedOption
import io.trugraph.formscript.ast.Document
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.LiteralExpression
import io.trugraph.formscript.ast.OptionsAttribute
import io.trugraph.formscript.ast.OutputEntry
import io.trugraph.formscript.ast.RelationStatement
import io.trugraph.formscript.ast.StaticOption
import io.trugraph.formscript.ast.TypeReference
import io.trugraph.formscript.ast.Validation
import io.trugraph.formscript.lexer.Literal

/** The kinds of block that hold data (Spec-7.1, Spec-7.14). */
enum class EntityKind { FIELD, CHOICE, GROUP, REPEAT, SECTION, PAGE, STATE }

/** A declared option of a field's choice set (Spec-4.25). */
data class OptionModel(
    val key: String,
    val label: String?,
    val expression: Expression?,
)

/** A member of a `state` block (Spec-8.5). */
data class StateMemberModel(val name: String, val expression: Expression)

/** A `state` declaration; it contributes no data level (Spec-7.1, Spec-8.5). */
data class StateModel(
    val name: String,
    val members: List<StateMemberModel>,
    val scope: Scope,
)

/** An entity of the form: a block that holds data or structures it. */
data class FieldModel(
    val path: List<String>,
    val key: String,
    val name: String,
    val kind: EntityKind,
    val type: TypeReference?,
    val constraints: List<Validation>,
    val whenExpression: Expression?,
    val valueExpression: Expression?,
    val defaultExpression: Expression?,
    val overridable: Boolean,
    val readonlyExpression: Expression?,
    val options: List<OptionModel>,
    val optionsFrom: String?,
    /** The order in which the entity appears in the document (Spec-9.9). */
    val order: Int,
    val parent: FieldModel?,
    /** The children of the entity, in document order. */
    val children: MutableList<FieldModel>,
    /** The path of the innermost enclosing repeat, or null. */
    val repeatPath: List<String>?,
    /** The scope the entity's body is written in (Spec-6.20). */
    val scope: Scope,
    val declaration: Declaration?,
)

/** An equation of a `relation` (Spec-8.8). */
data class RelationEquationModel(val path: List<String>, val value: Expression)

/** A `relation` declaration (Spec-8.8). */
data class RelationModel(
    val name: String,
    val hold: List<String>,
    val equations: List<RelationEquationModel>,
)

/** The model of a whole document: every entity, the relations and the output. */
class FormModel(
    val document: Document,
    val name: String,
    val version: String,
    val profile: String,
    val strict: Boolean,
    val entities: List<FieldModel>,
    val byKey: Map<String, FieldModel>,
    val states: List<StateModel>,
    val statesByName: Map<String, StateModel>,
    val relations: List<RelationModel>,
    val output: List<OutputEntry>,
    val rootScope: Scope,
) {
    /** The entities of a kind, in document order. */
    fun entitiesOfKind(kind: EntityKind): List<FieldModel> = entities.filter { it.kind == kind }

    /** The repeat that encloses a path, or null. */
    fun enclosingRepeat(path: List<String>): FieldModel? {
        for (length in path.size - 1 downTo 1) {
            val candidate = byKey.get(path.take(length).joinToString("."))
            if (candidate != null && candidate.kind == EntityKind.REPEAT) return candidate
        }
        return null
    }
}

/** The expression of an attribute, or null when the block does not carry it. */
fun attributeExpression(block: Block, name: String): Expression? =
    block.statements.filterIsInstance<Attribute>().firstOrNull { it.name == name }?.value

/** The boolean an expression denotes, or null when it is not a boolean literal. */
fun literalBoolean(expression: Expression?): Boolean? {
    val literal = (expression as? LiteralExpression)?.literal as? Literal.Flag ?: return null
    return literal.value
}

/** The string an expression denotes, or null when it is not a string literal. */
fun literalString(expression: Expression?): String? =
    ((expression as? LiteralExpression)?.literal as? Literal.Text)?.value

/** Builds the model of a document. */
fun buildFormModel(document: Document): FormModel {
    val scopeResult = buildScopes(document)
    val declarations = scopeResult.declarations.associateBy { it.path.joinToString(".") }

    val entities = mutableListOf<FieldModel>()
    val relations = mutableListOf<RelationModel>()
    var order = 0

    fun visit(block: Block, prefix: List<String>, hierarchy: List<String>, parent: FieldModel?, repeatPath: List<String>?) {
        for (statement in block.statements) {
            if (statement is BlockDefinition) {
                // Spec-7.1: a state is not an entity and contributes no data level.
                if (statement.kind == BlockKind.STATE) continue
                val kind = entityKind(statement.kind)
                // Spec-7.14: a section and a page introduce no data level.
                val dataBearing = isDataBearing(declarationKind(statement.kind))
                val path = if (dataBearing) prefix + statement.name else prefix
                val key = if (dataBearing) {
                    path.joinToString(".")
                } else {
                    "#" + (hierarchy + statement.name).joinToString(".")
                }
                val declaration = declarations[key]
                val scope = declaration?.scope?.parent ?: scopeResult.root

                val options = mutableListOf<OptionModel>()
                for (inner in statement.body.statements) {
                    if (inner !is OptionsAttribute) continue
                    for (option in inner.options.entries) {
                        when (option) {
                            is StaticOption -> options += OptionModel(option.key, option.label, null)
                            is ComputedOption -> options += OptionModel(option.key, null, option.label)
                        }
                    }
                }
                val optionsFrom = attributeExpression(statement.body, "optionsFrom")
                val optionsFromName = (optionsFrom as? io.trugraph.formscript.ast.ReferenceExpression)?.path?.lastOrNull()

                val model = FieldModel(
                    path = path,
                    key = key,
                    name = statement.name,
                    kind = kind,
                    type = declaration?.type,
                    constraints = collectConstraints(statement.body),
                    whenExpression = attributeExpression(statement.body, "when"),
                    valueExpression = attributeExpression(statement.body, "value"),
                    defaultExpression = attributeExpression(statement.body, "default"),
                    overridable = literalBoolean(attributeExpression(statement.body, "overridable")) == true,
                    readonlyExpression = attributeExpression(statement.body, "readonly"),
                    options = options,
                    optionsFrom = optionsFromName,
                    order = order,
                    parent = parent,
                    children = mutableListOf(),
                    repeatPath = repeatPath,
                    scope = scope,
                    declaration = declaration,
                )
                order += 1
                entities += model

                val childRepeat = if (kind == EntityKind.REPEAT) path else repeatPath
                visit(statement.body, path, hierarchy + statement.name, model, childRepeat)
                continue
            }

            if (statement is RelationStatement) {
                relations += RelationModel(
                    name = statement.name,
                    hold = statement.held,
                    equations = statement.equations.map { RelationEquationModel(it.path, it.value) },
                )
            }
        }
    }

    visit(document.form.body, emptyList(), emptyList(), null, null)

    val states = mutableListOf<StateModel>()
    fun collectStates(block: Block) {
        for (statement in block.statements) {
            if (statement !is BlockDefinition) continue
            if (statement.kind == BlockKind.STATE) {
                val declaration = scopeResult.root.declarations[statement.name]
                val members = statement.body.statements.filterIsInstance<Attribute>()
                    .map { StateMemberModel(it.name, it.value) }
                states += StateModel(statement.name, members, declaration?.scope ?: scopeResult.root)
                continue
            }
            collectStates(statement.body)
        }
    }
    collectStates(document.form.body)

    // The children of every entity, in document order. The children are attached to
    // the entity itself, so that a child read through a parent is the same entity the
    // model holds.
    for (model in entities) {
        model.parent?.children?.add(model)
    }
    val byKey = entities.associateBy { it.key }

    val outputStatements = document.form.body.statements
        .filterIsInstance<io.trugraph.formscript.ast.OutputStatement>()

    // Spec-4.67: a form with no `output` block submits everything — every
    // declared field, choice, and repeat, in declaration order, each at its
    // own data path and with its declared type (a repeat's entry is `array`).
    val output = if (outputStatements.isNotEmpty()) {
        outputStatements.flatMap { it.entries }
    } else {
        entities.sortedBy { it.order }
            .filter { it.kind == EntityKind.FIELD || it.kind == EntityKind.CHOICE || it.kind == EntityKind.REPEAT }
            .map {
                OutputEntry(
                    it.path,
                    it.type ?: io.trugraph.formscript.ast.ArrayType(null, io.trugraph.formscript.ast.AnyType),
                )
            }
    }

    return FormModel(
        document = document,
        name = document.form.name,
        version = document.form.version,
        profile = document.form.metadata.firstOrNull { it.first == "profile" }?.second ?: "core-2026.1",
        strict = literalBoolean(attributeExpression(document.form.body, "strict")) == true,
        entities = entities,
        byKey = byKey,
        states = states,
        statesByName = states.associateBy { it.name },
        relations = relations,
        output = output,
        rootScope = scopeResult.root,
    )
}

/**
 * Every constraint declared on a block, in document order (Spec-10.5).
 *
 * The `required` property is sugar for a `required` constraint (Spec-8.29): the
 * expression is the constraint's guard, so `required = false` never binds and
 * `required = <expression>` binds only when the expression is true.
 */
private fun collectConstraints(body: io.trugraph.formscript.ast.Block): List<io.trugraph.formscript.ast.Validation> {
    val constraints = mutableListOf<io.trugraph.formscript.ast.Validation>()
    for (statement in body.statements) {
        when {
            statement is io.trugraph.formscript.ast.ValidateStatement -> constraints += statement.constraints
            statement is io.trugraph.formscript.ast.Attribute && statement.name == "required" -> {
                val binds = statement.value is io.trugraph.formscript.ast.LiteralExpression &&
                    statement.value.literal == io.trugraph.formscript.lexer.Literal.Flag(true)
                constraints += io.trugraph.formscript.ast.Validation(
                    "error",
                    io.trugraph.formscript.ast.SimpleConstraint("required", if (binds) null else statement.value),
                )
            }
        }
    }
    return constraints
}

private fun entityKind(kind: BlockKind): EntityKind = when (kind) {    BlockKind.FIELD -> EntityKind.FIELD
    BlockKind.CHOICE -> EntityKind.CHOICE
    BlockKind.GROUP -> EntityKind.GROUP
    BlockKind.REPEAT -> EntityKind.REPEAT
    BlockKind.SECTION -> EntityKind.SECTION
    BlockKind.PAGE -> EntityKind.PAGE
    BlockKind.STATE -> EntityKind.STATE
}

private fun declarationKind(kind: BlockKind): DeclarationKind = when (kind) {
    BlockKind.FIELD -> DeclarationKind.FIELD
    BlockKind.CHOICE -> DeclarationKind.CHOICE
    BlockKind.GROUP -> DeclarationKind.GROUP
    BlockKind.REPEAT -> DeclarationKind.REPEAT
    BlockKind.SECTION -> DeclarationKind.SECTION
    BlockKind.PAGE -> DeclarationKind.PAGE
    BlockKind.STATE -> DeclarationKind.STATE
}
