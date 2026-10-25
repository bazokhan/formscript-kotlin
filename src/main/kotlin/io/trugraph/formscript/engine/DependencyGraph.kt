package io.trugraph.formscript.engine

import io.trugraph.formscript.analysis.Declaration
import io.trugraph.formscript.analysis.DeclarationKind
import io.trugraph.formscript.analysis.Scope
import io.trugraph.formscript.analysis.childExpressions
import io.trugraph.formscript.analysis.referencePath
import io.trugraph.formscript.analysis.resolveReference
import io.trugraph.formscript.ast.CallExpression
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.RuntimeExpression

/** The kinds of node the graph holds (Spec-9.3). */
enum class NodeKind { VALUE, APPLICABILITY, DERIVED, RELATION, COLLECTION, STATE }

/** A node of the dependency graph. */
data class GraphNode(
    val id: String,
    val kind: NodeKind,
    val key: String,
    val path: List<String>,
    val property: String,
    /** The document order of the node, for tie-breaking (Spec-9.9). */
    val order: Int,
)

fun valueNodeId(key: String): String = "value:$key"

fun applicabilityNodeId(key: String): String = "applicability:$key"

fun derivedNodeId(key: String, property: String): String = "derived:$key:$property"

fun collectionNodeId(key: String): String = "collection:$key"

/** The node that holds the number of elements in a repeat (Spec-9.14). */
fun countNodeId(key: String): String = "count:$key"

fun relationNodeId(name: String, key: String): String = "relation:$name:$key"

fun stateNodeId(name: String): String = "state:$name"

/** The node that holds `$form.valid` (Spec-10.17). */
const val FORM_VALID_NODE_ID = "form:valid"

/** Whether an expression reads `$form.valid`. */
fun readsFormValid(expression: Expression): Boolean {
    var found = false
    fun walk(node: Expression) {
        if (found) return
        if (node is RuntimeExpression && node.path.firstOrNull() == "form" && node.path.getOrNull(1) == "valid") {
            found = true
            return
        }
        for (child in childExpressions(node)) walk(child)
    }
    walk(expression)
    return found
}

/** Whether an expression reads `position()` (Spec-6.54). */
fun readsPosition(expression: Expression): Boolean {
    var found = false
    fun walk(node: Expression) {
        if (found) return
        if (node is CallExpression && node.callee == "position") {
            found = true
            return
        }
        for (child in childExpressions(node)) walk(child)
    }
    walk(expression)
    return found
}

/** The longest prefix of a path that names a declaration (Spec-6.20). */
fun resolveLongest(scope: Scope, path: List<String>): Declaration? {
    for (length in path.size downTo 1) {
        val declaration = resolveReference(scope, path.take(length))
        if (declaration != null) return declaration
    }
    return null
}

/** The declaration paths an expression reads. */
fun readPaths(expression: Expression, scope: Scope): List<String> {
    val found = mutableListOf<String>()

    fun walk(node: Expression) {
        val path = referencePath(node)
        if (path != null) {
            val declaration = resolveLongest(scope, path)
            if (declaration != null) {
                found += declaration.path.joinToString(".")
                return
            }
        }
        for (child in childExpressions(node)) walk(child)
    }

    walk(expression)
    return found
}

/** The states an expression reads (Spec-8.7). */
fun stateReads(expression: Expression, scope: Scope): List<String> {
    val found = mutableListOf<String>()

    fun walk(node: Expression) {
        val path = referencePath(node)
        if (path != null) {
            val declaration = resolveLongest(scope, path)
            val name = stateNameOf(declaration)
            if (name != null) {
                found += name
                return
            }
        }
        for (child in childExpressions(node)) walk(child)
    }

    walk(expression)
    return found
}

private fun stateNameOf(declaration: Declaration?): String? = when {
    declaration == null -> null
    declaration.kind == DeclarationKind.STATE -> declaration.name
    declaration.kind == DeclarationKind.STATE_MEMBER -> declaration.path.firstOrNull()
    else -> null
}

/**
 * The paths a form-state builtin is given (Spec-6.38, Spec-8.22).
 *
 * `isActive(path)`, `shadow(path)`, and `isOverridden(path)` name a path, and the
 * answer they give is a property of that path, so the expression that calls them
 * reads it.
 */
fun formStateReads(expression: Expression): List<String> {
    val found = mutableListOf<String>()

    fun walk(node: Expression) {
        if (node is CallExpression && node.callee in FORM_STATE_BUILTINS) {
            val path = pathArgument(node.args.firstOrNull())
            if (path != null) found += path.joinToString(".")
        }
        for (child in childExpressions(node)) walk(child)
    }

    walk(expression)
    return found
}

/** The builtins whose argument is a path. */
private val FORM_STATE_BUILTINS = setOf("isActive", "shadow", "isOverridden")

/** The path a form-state builtin is given, when it is written as a literal. */
private fun pathArgument(argument: Expression?): List<String>? {
    if (argument !is io.trugraph.formscript.ast.ArrayExpression) return null
    val segments = mutableListOf<String>()
    for (item in argument.items) {
        val literal = (item as? io.trugraph.formscript.ast.LiteralExpression)?.literal
        if (literal !is io.trugraph.formscript.lexer.Literal.Text) return null
        segments += literal.value
    }
    return if (segments.isEmpty()) null else segments
}

/** The dependency graph of §9.2: an edge `X → Y` exists iff expression `Y` reads node `X`. */
class DependencyGraph(
    val nodes: List<GraphNode>,
    val nodeById: Map<String, GraphNode>,
    /** A node id and the node ids it reads. */
    val reads: Map<String, List<String>>,
    /** A node id and the node ids that read it. */
    val dependents: Map<String, List<String>>,
) {
    /** A cycle in the graph, or null when it is acyclic (Spec-9.4). */
    fun findCycle(): List<String>? {
        val state = mutableMapOf<String, String>()
        val stack = mutableListOf<String>()

        fun visit(id: String): List<String>? {
            when (state[id]) {
                "done" -> return null
                "visiting" -> {
                    val index = stack.indexOf(id)
                    return stack.subList(index, stack.size).toList() + id
                }
            }
            state[id] = "visiting"
            stack += id
            for (dependency in reads[id] ?: emptyList()) {
                val cycle = visit(dependency)
                if (cycle != null) return cycle
            }
            stack.removeAt(stack.size - 1)
            state[id] = "done"
            return null
        }

        for (node in nodes) {
            val cycle = visit(node.id)
            if (cycle != null) return cycle
        }
        return null
    }

    /** The transitive closure of the changed nodes over the graph (Spec-9.6, step 3). */
    fun dirtyFrom(changed: Iterable<String>): Set<String> {
        val dirty = linkedSetOf<String>()
        val queue = ArrayDeque<String>()
        for (id in changed) {
            if (!nodeById.containsKey(id)) continue
            dirty += id
            queue.addLast(id)
        }
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            for (dependent in dependents[id] ?: emptyList()) {
                if (dependent in dirty) continue
                dirty += dependent
                queue.addLast(dependent)
            }
        }
        return dirty
    }

    /**
     * The topological order of the dirty nodes (Spec-9.6, step 4).
     *
     * Ties are broken by document order (Spec-9.9).
     */
    fun topologicalOrder(dirty: Set<String>): List<String> {
        val remaining = mutableMapOf<String, Int>()
        val members = dirty.filter { nodeById.containsKey(it) }

        for (id in members) {
            val dependencies = (reads[id] ?: emptyList()).filter { it in dirty }
            remaining[id] = dependencies.size
        }

        val ready = members.filter { remaining[it] == 0 }.toMutableList()
        val order = mutableListOf<String>()

        while (ready.isNotEmpty()) {
            var bestIndex = 0
            for (index in 1 until ready.size) {
                val candidate = nodeById[ready[index]] ?: continue
                val current = nodeById[ready[bestIndex]] ?: continue
                if (candidate.order < current.order) bestIndex = index
            }
            val next = ready.removeAt(bestIndex)
            order += next

            for (dependent in dependents[next] ?: emptyList()) {
                if (dependent !in dirty) continue
                val count = remaining[dependent] ?: continue
                remaining[dependent] = count - 1
                if (count - 1 == 0) ready += dependent
            }
        }

        return order
    }
}

/** Builds the dependency graph of §9.2. */
fun buildDependencyGraph(model: FormModel, holders: Map<String, String>): DependencyGraph {
    val nodes = linkedMapOf<String, GraphNode>()
    val reads = linkedMapOf<String, LinkedHashSet<String>>()
    var order = 0

    fun addNode(id: String, kind: NodeKind, key: String, path: List<String>, property: String): String {
        if (nodes.containsKey(id)) return id
        nodes[id] = GraphNode(id, kind, key, path, property, order)
        order += 1
        return id
    }

    fun addRead(nodeId: String, dependencyId: String) {
        if (nodeId == dependencyId) return
        reads.getOrPut(nodeId) { linkedSetOf() } += dependencyId
    }

    val holderOf = mutableMapOf<String, String>()
    for (relation in model.relations) {
        holderOf[relation.name] = holders[relation.name] ?: relation.hold.joinToString(".")
    }

    val relationOfMember = mutableMapOf<String, Pair<String, String>>()
    for (relation in model.relations) {
        val held = holderOf[relation.name] ?: relation.hold.joinToString(".")
        for (member in relation.equations) {
            relationOfMember[member.path.joinToString(".")] = relation.name to held
        }
    }

    /** The node that produces a path's value. */
    fun producerOf(key: String): String? {
        val entity = model.byKey[key] ?: return null
        if (entity.kind == EntityKind.REPEAT) return collectionNodeId(key)
        if (entity.kind == EntityKind.GROUP) return derivedNodeId(key, "composition")
        if (entity.valueExpression != null) {
            // An overridable field has two producers: the computed value, and the
            // manual value that overrides it. Its effective content is the value node,
            // which reads the computed one.
            return if (entity.overridable) valueNodeId(key) else derivedNodeId(key, "value")
        }
        val relation = relationOfMember[key]
        if (relation != null && relation.second != key) return relationNodeId(relation.first, key)
        return valueNodeId(key)
    }

    /** The applicability node of an entity, when it has one. */
    fun applicabilityOf(key: String): String? {
        val entity = model.byKey[key] ?: return null
        if (entity.whenExpression == null) return null
        return applicabilityNodeId(key)
    }

    fun ancestorsOfKey(key: String): List<String> {
        val segments = key.split(".")
        val ancestors = mutableListOf<String>()
        for (length in 1 until segments.size) ancestors += segments.take(length).joinToString(".")
        return ancestors
    }

    fun addPathReads(nodeId: String, key: String) {
        val producer = producerOf(key)
        if (producer != null) addRead(nodeId, producer)
        val applicability = applicabilityOf(key)
        if (applicability != null) addRead(nodeId, applicability)
        for (ancestor in ancestorsOfKey(key)) {
            val ancestorApplicability = applicabilityOf(ancestor)
            if (ancestorApplicability != null) addRead(nodeId, ancestorApplicability)
        }
    }

    fun addExpressionReads(nodeId: String, expression: Expression, scope: Scope, entity: FieldModel?) {
        for (key in readPaths(expression, scope)) addPathReads(nodeId, key)
        for (key in formStateReads(expression)) addPathReads(nodeId, key)
        for (name in stateReads(expression, scope)) addRead(nodeId, stateNodeId(name))
        if (readsFormValid(expression)) addRead(nodeId, FORM_VALID_NODE_ID)
        if (entity != null && readsPosition(expression)) {
            // The answer to `position()` changes when the repeat gains or loses an
            // element, so the expression reads the repeat's element count, and not
            // the repeat's value, which is composed of the elements themselves.
            val repeat = model.enclosingRepeat(entity.path)
            if (repeat != null) addRead(nodeId, countNodeId(repeat.key))
        }
    }

    addNode(FORM_VALID_NODE_ID, NodeKind.DERIVED, "", emptyList(), "form-valid")

    // The value nodes of the input fields.
    for (entity in model.entities) {
        if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
        if (entity.valueExpression != null) continue
        val relation = relationOfMember[entity.key]
        if (relation != null && relation.second != entity.key) continue
        addNode(valueNodeId(entity.key), NodeKind.VALUE, entity.key, entity.path, "content")
    }

    // The value node of an overridable derived field holds its effective content: the
    // manual value while the source is manual, and the computed value otherwise.
    for (entity in model.entities) {
        if (entity.kind != EntityKind.FIELD && entity.kind != EntityKind.CHOICE) continue
        if (entity.valueExpression == null || !entity.overridable) continue
        val id = addNode(valueNodeId(entity.key), NodeKind.VALUE, entity.key, entity.path, "content")
        addRead(id, derivedNodeId(entity.key, "value"))
    }

    // The collection and count nodes of the repeats.
    for (entity in model.entities) {
        if (entity.kind != EntityKind.REPEAT) continue
        addNode(collectionNodeId(entity.key), NodeKind.COLLECTION, entity.key, entity.path, "elements")
        addNode(countNodeId(entity.key), NodeKind.COLLECTION, entity.key, entity.path, "count")
    }

    // The state nodes (Spec-8.5).
    for (state in model.states) {
        val id = addNode(stateNodeId(state.name), NodeKind.STATE, state.name, listOf(state.name), "state")
        for (member in state.members) addExpressionReads(id, member.expression, state.scope, null)
    }

    // The composition nodes of the groups.
    for (entity in model.entities) {
        if (entity.kind != EntityKind.GROUP) continue
        addNode(derivedNodeId(entity.key, "composition"), NodeKind.DERIVED, entity.key, entity.path, "composition")
    }

    // The derived nodes of the expressions.
    for (entity in model.entities) {
        val whenExpression = entity.whenExpression
        if (whenExpression != null) {
            val id = addNode(
                applicabilityNodeId(entity.key),
                NodeKind.APPLICABILITY,
                entity.key,
                entity.path,
                "when",
            )
            addExpressionReads(id, whenExpression, entity.scope, entity)
        }

        val valueExpression = entity.valueExpression
        if (valueExpression != null) {
            val id = addNode(derivedNodeId(entity.key, "value"), NodeKind.DERIVED, entity.key, entity.path, "value")
            addExpressionReads(id, valueExpression, entity.scope, entity)
        }

        val defaultExpression = entity.defaultExpression
        if (defaultExpression != null) {
            val id = addNode(valueNodeId(entity.key), NodeKind.VALUE, entity.key, entity.path, "content")
            addExpressionReads(id, defaultExpression, entity.scope, entity)
        }

        val readonlyExpression = entity.readonlyExpression
        if (readonlyExpression != null) {
            val id = addNode(derivedNodeId(entity.key, "readonly"), NodeKind.DERIVED, entity.key, entity.path, "readonly")
            addExpressionReads(id, readonlyExpression, entity.scope, entity)
        }

        for (option in entity.options) {
            val expression = option.expression ?: continue
            val id = addNode(derivedNodeId(entity.key, "options"), NodeKind.DERIVED, entity.key, entity.path, "options")
            addExpressionReads(id, expression, entity.scope, entity)
        }

        for (index in entity.constraints.indices) {
            val validation = entity.constraints[index]
            val guard = validation.constraint.guard() ?: continue
            val id = addNode(
                derivedNodeId(entity.key, "constraint-guard:$index"),
                NodeKind.DERIVED,
                entity.key,
                entity.path,
                "constraint-guard",
            )
            addExpressionReads(id, guard, entity.scope, entity)
        }

        for (index in entity.constraints.indices) {
            val validation = entity.constraints[index]
            val constraint = validation.constraint
            if (constraint !is io.trugraph.formscript.ast.ValueConstraint || constraint.name != "custom") continue
            val id = addNode(
                derivedNodeId(entity.key, "validate:$index"),
                NodeKind.DERIVED,
                entity.key,
                entity.path,
                "validate",
            )
            addExpressionReads(id, constraint.value, entity.scope, entity)
        }
    }

    // The relation nodes of the members that are not held.
    for (relation in model.relations) {
        val held = holderOf[relation.name] ?: relation.hold.joinToString(".")
        for (equation in relation.equations) {
            val key = equation.path.joinToString(".")
            if (key == held) continue
            val entity = model.byKey[key] ?: continue
            val id = addNode(relationNodeId(relation.name, key), NodeKind.RELATION, key, entity.path, "equation")
            addExpressionReads(id, equation.value, entity.scope, entity)
            for (member in relation.equations) {
                val memberKey = member.path.joinToString(".")
                if (memberKey == key) continue
                val producer = producerOf(memberKey)
                if (producer != null) addRead(id, producer)
            }
        }
    }

    // A composition node reads its members; a collection node reads its elements.
    // A read of a path is a read of the applicability of every entity that encloses
    // it (Spec-9.3), so a composition is computed after the guard of its own group
    // has been read, and not one transaction behind it.
    for (entity in model.entities) {
        if (entity.kind == EntityKind.GROUP) {
            val id = derivedNodeId(entity.key, "composition")
            for (child in entity.children) addPathReads(id, child.key)
            continue
        }
        if (entity.kind == EntityKind.REPEAT) {
            val id = collectionNodeId(entity.key)
            for (child in entity.children) addPathReads(id, child.key)
        }
    }

    // The applicability of an entity depends on the applicability of its ancestors.
    for (entity in model.entities) {
        if (entity.whenExpression == null) continue
        val id = applicabilityNodeId(entity.key)
        for (ancestor in ancestorsOfKey(entity.key)) {
            val ancestorApplicability = applicabilityOf(ancestor)
            if (ancestorApplicability != null) addRead(id, ancestorApplicability)
        }
    }

    val dependents = mutableMapOf<String, MutableList<String>>()
    for ((id, dependencies) in reads) {
        for (dependency in dependencies) {
            dependents.getOrPut(dependency) { mutableListOf() } += id
        }
    }

    return DependencyGraph(
        nodes = nodes.values.toList(),
        nodeById = nodes,
        reads = reads.mapValues { it.value.toList() },
        dependents = dependents.mapValues { it.value.toList() },
    )
}

/** The guard of a constraint, when it has one. */
private fun io.trugraph.formscript.ast.Constraint.guard(): Expression? = when (this) {
    is io.trugraph.formscript.ast.SimpleConstraint -> guard
    is io.trugraph.formscript.ast.ValueConstraint -> guard
    is io.trugraph.formscript.ast.ListConstraint -> guard
    is io.trugraph.formscript.ast.PathConstraint -> guard
    is io.trugraph.formscript.ast.CrossConstraint -> guard
}
