package io.trugraph.formscript.analysis

import io.trugraph.formscript.ast.ArrayExpression
import io.trugraph.formscript.ast.ArrayType
import io.trugraph.formscript.ast.BinaryExpression
import io.trugraph.formscript.ast.CallExpression
import io.trugraph.formscript.ast.ComprehensionExpression
import io.trugraph.formscript.ast.Expression
import io.trugraph.formscript.ast.LiteralExpression
import io.trugraph.formscript.ast.ReferenceExpression

/** What an expression costs, or why its cost is not bounded. */
sealed interface CostBreakdown {
    data class Finite(val cost: Long) : CostBreakdown

    data class Unbounded(val reason: String) : CostBreakdown
}

/** The ceiling on the static cost of one expression (Spec-6.6, profile `core-2026.1`). */
const val MAX_EXPRESSION_COST = 100_000L

/** The ceiling on the static cost of one document (Spec-6.6, profile `core-2026.1`). */
const val MAX_DOCUMENT_COST = 1_000_000L

/**
 * The static cost of an expression (Spec-6.45).
 *
 * Literals cost 0, a field reference costs 1, and a binary operator costs
 * `1 + left + right`. A comprehension costs its body multiplied by the number of
 * iterations, which is unknown when the collection it iterates has no declared
 * maximum size — an unbounded cost (Spec-6.47).
 */
fun costOf(expression: Expression, scope: Scope): CostBreakdown = when (expression) {
    is LiteralExpression -> CostBreakdown.Finite(0)
    is ReferenceExpression -> CostBreakdown.Finite(1)
    is BinaryExpression -> {
        val left = costOf(expression.left, scope)
        if (left is CostBreakdown.Unbounded) return left
        val right = costOf(expression.right, scope)
        if (right is CostBreakdown.Unbounded) return right
        CostBreakdown.Finite(1 + left.finite() + right.finite())
    }
    is CallExpression -> {
        var total = 1L
        for (argument in expression.args) {
            val cost = costOf(argument, scope)
            if (cost is CostBreakdown.Unbounded) return cost
            total += cost.finite()
        }
        CostBreakdown.Finite(total)
    }
    is ArrayExpression -> CostBreakdown.Finite(expression.items.size.toLong())
    is ComprehensionExpression -> {
        val iterations = maxIterations(expression.source, scope)
        if (iterations == null) {
            return CostBreakdown.Unbounded("the iterated collection has no declared maximum size")
        }
        val body = costOf(expression.body, scope)
        if (body is CostBreakdown.Unbounded) return body
        CostBreakdown.Finite(body.finite() * iterations)
    }
    else -> {
        var total = 1L
        for (child in childExpressions(expression)) {
            val cost = costOf(child, scope)
            if (cost is CostBreakdown.Unbounded) return cost
            total += cost.finite()
        }
        CostBreakdown.Finite(total)
    }
}

/** The cost of a breakdown that is not unbounded. */
private fun CostBreakdown.finite(): Long = when (this) {
    is CostBreakdown.Finite -> cost
    is CostBreakdown.Unbounded -> 0
}

/**
 * The declared maximum size of an iterated collection.
 *
 * `null` means the collection is unbounded, which the cost model rejects
 * (Spec-6.47).
 */
fun maxIterations(collection: Expression, scope: Scope): Long? {
    val path = referencePath(collection) ?: return null
    val declaration = resolvePath(scope, path) ?: return null
    if (declaration.kind == DeclarationKind.REPEAT) return declaration.max
    val type = declaration.type as? ArrayType ?: return null
    return type.bound?.upper
}
