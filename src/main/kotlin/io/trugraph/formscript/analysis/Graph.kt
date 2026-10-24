package io.trugraph.formscript.analysis

import io.trugraph.formscript.ast.AbsenceTestExpression
import io.trugraph.formscript.ast.ArrayExpression
import io.trugraph.formscript.ast.BinaryExpression
import io.trugraph.formscript.ast.BetweenExpression
import io.trugraph.formscript.ast.CallExpression
import io.trugraph.formscript.ast.ComprehensionExpression
import io.trugraph.formscript.ast.ConditionalExpression
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.IndexExpression
import io.trugraph.formscript.ast.IsLiteralExpression
import io.trugraph.formscript.ast.LogicalExpression
import io.trugraph.formscript.ast.MatchesExpression
import io.trugraph.formscript.ast.ObjectExpression
import io.trugraph.formscript.ast.ReferenceExpression
import io.trugraph.formscript.ast.SelectorExpression
import io.trugraph.formscript.ast.TernaryExpression
import io.trugraph.formscript.ast.UnaryExpression
import io.trugraph.formscript.ast.WildcardExpression

/** The path a reference expression names, or null when it is not a plain path. */
fun referencePath(expression: Expression): List<String>? = when (expression) {
    is ReferenceExpression -> expression.path
    is SelectorExpression -> referencePath(expression.target)?.plus(expression.name)
    else -> null
}

/** The expressions inside an expression. */
fun childExpressions(expression: Expression): List<Expression> = when (expression) {
    is BinaryExpression -> listOf(expression.left, expression.right)
    is LogicalExpression -> listOf(expression.left, expression.right)
    is UnaryExpression -> listOf(expression.operand)
    is SelectorExpression -> listOf(expression.target)
    is WildcardExpression -> listOf(expression.target)
    is IndexExpression -> listOf(expression.target, expression.index)
    is AbsenceTestExpression -> listOf(expression.subject)
    is BetweenExpression -> listOf(expression.subject, expression.lower, expression.upper)
    is MatchesExpression -> listOf(expression.subject, expression.pattern)
    is TernaryExpression -> listOf(expression.condition, expression.then, expression.otherwise)
    is ConditionalExpression -> listOf(expression.condition, expression.then, expression.otherwise)
    is ArrayExpression -> expression.items
    is ObjectExpression -> expression.entries.map { it.value }
    is ComprehensionExpression -> listOfNotNull(expression.source, expression.body, expression.accumulator)
    is CallExpression -> expression.args
    is IsLiteralExpression -> listOf(expression.subject)
    else -> emptyList()
}

/** The declaration paths an expression reads. */
fun readPaths(expression: Expression, scope: Scope): List<String> {
    val found = mutableListOf<String>()

    fun walk(node: Expression) {
        val path = referencePath(node)
        if (path != null) {
            val declaration = resolvePath(scope, path)
            if (declaration != null) found += declaration.path.joinToString(".")
            return
        }
        for (child in childExpressions(node)) walk(child)
    }

    walk(expression)
    return found
}

/** Finds a cycle by depth-first search with a colouring scheme (Spec-9.4). */
fun findCycle(graph: Map<String, List<String>>): List<String>? {
    val state = mutableMapOf<String, String>()
    val stack = mutableListOf<String>()

    fun visit(node: String): List<String>? {
        when (state[node]) {
            "done" -> return null
            "visiting" -> {
                val index = stack.indexOf(node)
                return stack.subList(index, stack.size).toList() + node
            }
        }

        state[node] = "visiting"
        stack += node
        for (dependency in graph[node] ?: emptyList()) {
            val cycle = visit(dependency)
            if (cycle != null) return cycle
        }
        stack.removeAt(stack.size - 1)
        state[node] = "done"
        return null
    }

    for (node in graph.keys) {
        val cycle = visit(node)
        if (cycle != null) return cycle
    }
    return null
}
