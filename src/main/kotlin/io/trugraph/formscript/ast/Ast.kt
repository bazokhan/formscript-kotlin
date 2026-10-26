package io.trugraph.formscript.ast

import io.trugraph.formscript.lexer.Literal
import java.math.BigDecimal

/** The syntax tree of a FormScript document, as §4 defines it. */
sealed interface Node

data class Document(val topLevel: List<TopLevel>, val form: FormDefinition) : Node

sealed interface TopLevel : Node

data class IncludeDirective(
    val path: String,
    val alias: String?,
    /** The values supplied to the module's parameters (Spec-4.56). */
    val arguments: List<ParameterValue> = emptyList(),
) : TopLevel

/** One value supplied to a module's parameter (Spec-4.56). */
data class ParameterValue(val name: String, val value: Expression) : Node

data class ImportDirective(val path: String, val alias: String) : TopLevel

data class NamespaceDefinition(val name: String, val body: Block) : TopLevel

data class FormDefinition(
    val name: String,
    val version: String,
    val metadata: List<Pair<String, String>>,
    val body: Block,
) : Node

data class Block(val statements: List<Statement>) : Node

enum class BlockKind { FIELD, GROUP, REPEAT, SECTION, CHOICE, STATE, PAGE }

sealed interface Statement : Node

data class Attribute(val name: String, val value: Expression) : Statement

data class TypedAttribute(val type: TypeReference) : Statement

data class OptionsAttribute(val options: OptionsDefinition) : Statement

data class BlockDefinition(val kind: BlockKind, val name: String, val body: Block) : Statement

data class MatchStatement(val subject: Expression, val arms: List<MatchArm>) : Statement

data class ValidateStatement(val constraints: List<Validation>) : Statement

data class TextStatement(val entries: List<TextEntry>) : Statement

data class OutputStatement(val entries: List<OutputEntry>) : Statement

data class ActionStatement(val name: String, val body: Block) : Statement

data class SourceStatement(val name: String, val body: Block) : Statement

data class RelationStatement(
    val name: String,
    val held: List<String>,
    val equations: List<RelationEquation>,
) : Statement

data class DirectiveStatement(val directive: TopLevel) : Statement

/** A parameter of the document that declares it (Spec-4.54). */
data class ParameterStatement(val name: String, val value: Expression?) : Statement

sealed interface Body : Node

data class SingleStatement(val statement: Statement) : Body

data class BlockBody(val block: Block) : Body

sealed interface Pattern : Node

data class LiteralPattern(val literal: Literal) : Pattern

data class IsPattern(val subject: Expression, val literal: Literal) : Pattern

data object DefaultPattern : Pattern

data class MatchArm(val pattern: Pattern?, val body: Body) : Node

// ---------------------------------------------------------------- expressions

sealed interface Expression : Node

data class LiteralExpression(val literal: Literal) : Expression

/** A reference to a field: `name` or `a.b.c`. */
data class ReferenceExpression(val path: List<String>) : Expression

/** A runtime-resolved path: `$env.api`. */
data class RuntimeExpression(val path: List<String>) : Expression

data object SelfExpression : Expression

data class CallExpression(val callee: String, val args: List<Expression>) : Expression

data class SelectorExpression(val target: Expression, val name: String) : Expression

/**
 * The path of a reference expression, or null when it is not a plain path.
 *
 * A path is a name, or a name followed by property names: `a`, `a.b`, `a.b.c`.
 */
fun referencePath(expression: Expression): List<String>? = when (expression) {
    is ReferenceExpression -> expression.path
    is SelectorExpression -> referencePath(expression.target)?.plus(expression.name)
    else -> null
}

data class WildcardExpression(val target: Expression) : Expression

data class IndexExpression(val target: Expression, val index: Expression) : Expression

data class UnaryExpression(val operator: String, val operand: Expression) : Expression

data class BinaryExpression(val operator: String, val left: Expression, val right: Expression) : Expression

data class LogicalExpression(val operator: String, val left: Expression, val right: Expression) : Expression

data class AbsenceTestExpression(val subject: Expression, val test: String) : Expression

/** `subject is <literal>`, which only a `match` arm pattern admits (§4.3). */
data class IsLiteralExpression(val subject: Expression, val literal: Literal) : Expression

data class BetweenExpression(val subject: Expression, val lower: Expression, val upper: Expression) : Expression

data class MatchesExpression(val subject: Expression, val pattern: Expression) : Expression

data class TernaryExpression(
    val condition: Expression,
    val then: Expression,
    val otherwise: Expression,
) : Expression

data class ConditionalExpression(
    val condition: Expression,
    val then: Expression,
    val otherwise: Expression,
) : Expression

data class ArrayExpression(val items: List<Expression>) : Expression

data class ObjectExpression(val entries: List<ObjectEntry>) : Expression

data class ObjectEntry(val name: String, val value: Expression) : Node

data class ComprehensionExpression(
    val head: String,
    val variable: String,
    val source: Expression,
    val body: Expression,
    val accumulator: Expression?,
) : Expression

// ---------------------------------------------------------------- types

sealed interface TypeReference : Node

data object AnyType : TypeReference

data class ScalarType(val name: String, val bound: Bound? = null, val format: String? = null) : TypeReference

data class EnumType(val options: List<EnumOption>) : TypeReference

data class FileType(val formats: String, val size: SizeBound?) : TypeReference

data class ObjectType(val members: List<ObjectMember>) : TypeReference

data class ArrayType(val bound: Bound?, val element: TypeReference?) : TypeReference

data class Bound(val lower: Long?, val upper: Long?) : Node

data class EnumOption(val key: String, val label: String?) : Node

data class ObjectMember(val name: String, val type: TypeReference) : Node

data class SizeBound(val value: BigDecimal, val unit: String) : Node

// ---------------------------------------------------------------- choices

data class OptionsDefinition(val entries: List<OptionEntry>) : Node

sealed interface OptionEntry : Node

data class StaticOption(val key: String, val label: String) : OptionEntry

data class ComputedOption(val key: String, val label: Expression) : OptionEntry

// ---------------------------------------------------------------- validation

data class Validation(val severity: String, val constraint: Constraint) : Node

sealed interface Constraint : Node

data class SimpleConstraint(val name: String, val guard: Expression?) : Constraint

data class ValueConstraint(val name: String, val value: Expression, val guard: Expression?) : Constraint

data class ListConstraint(val name: String, val values: List<Expression>, val guard: Expression?) : Constraint

data class PathConstraint(val name: String, val path: List<String>, val guard: Expression?) : Constraint

data class CrossConstraint(val path: List<String>, val value: String, val guard: Expression?) : Constraint

// ---------------------------------------------------------------- text, output, relations

data class TextEntry(val key: String, val default: String?, val translations: Map<String, String>) : Node

data class OutputEntry(val path: List<String>, val type: TypeReference) : Node

data class RelationEquation(val path: List<String>, val value: Expression) : Node
