package io.trugraph.formscript.ast

/**
 * The parameters of a document, and the substitution of their values (§4.16).
 *
 * A parameter's value is substituted when the module is merged, so the merged
 * form contains no parameter and the runtime of the merged form is the runtime
 * of an ordinary form (Spec-4.59, Spec-4.62).
 */
object Parameters {

    /** A parameter of the document that declares it (Spec-4.54). */
    data class Declaration(val name: String, val value: Expression?)

    /** The parameters a form declares, by name. */
    fun collect(form: FormDefinition): Map<String, Declaration> {
        val parameters = mutableMapOf<String, Declaration>()
        for (statement in form.body.statements) {
            if (statement !is ParameterStatement) continue
            if (!parameters.containsKey(statement.name)) {
                parameters[statement.name] = Declaration(statement.name, statement.value)
            }
        }
        return parameters
    }

    /**
     * Every name the document uses for a declaration or a binding.
     *
     * The names of the parameters are not among them: a parameter is checked
     * against them, not with them (Spec-4.61).
     */
    fun names(document: Document): Set<String> {
        val names = mutableSetOf<String>()

        fun visitStatement(statement: Statement) {
            when (statement) {
                is BlockDefinition -> {
                    names.add(statement.name)
                    if (statement.kind == BlockKind.STATE) {
                        for (member in statement.body.statements) {
                            if (member is Attribute) names.add(member.name)
                        }
                    }
                    statement.body.statements.forEach(::visitStatement)
                }

                is ActionStatement -> {
                    names.add(statement.name)
                    statement.body.statements.forEach(::visitStatement)
                }

                is SourceStatement -> {
                    names.add(statement.name)
                    statement.body.statements.forEach(::visitStatement)
                }

                is RelationStatement -> names.add(statement.name)

                is MatchStatement -> for (arm in statement.arms) {
                    when (val body = arm.body) {
                        is BlockBody -> body.block.statements.forEach(::visitStatement)
                        is SingleStatement -> visitStatement(body.statement)
                    }
                }

                else -> Unit
            }
        }

        fun visitExpression(expression: Expression) {
            if (expression is ComprehensionExpression) names.add(expression.variable)
            for (child in children(expression)) visitExpression(child)
        }

        for (statement in document.form.body.statements) {
            visitStatement(statement)
            expressionsOf(statement).forEach(::visitExpression)
        }

        return names
    }

    /** Whether a value may be the value of a parameter (Spec-4.57). */
    fun isParameterValue(expression: Expression): Boolean = expression is LiteralExpression

    /**
     * Replaces every reference to a parameter with the parameter's value, and
     * drops the parameter declarations (Spec-4.59).
     */
    fun substitute(statements: List<Statement>, values: Map<String, Expression>): List<Statement> =
        statements.mapNotNull { statement ->
            if (statement is ParameterStatement) {
                null
            } else {
                substituteStatement(statement, values)
            }
        }

    private fun substituteStatement(statement: Statement, values: Map<String, Expression>): Statement =
        when (statement) {
            is Attribute -> statement.copy(value = substituteExpression(statement.value, values))
            is TypedAttribute -> statement
            is OptionsAttribute -> statement.copy(
                options = OptionsDefinition(
                    statement.options.entries.map { entry ->
                        when (entry) {
                            is StaticOption -> entry
                            is ComputedOption -> entry.copy(label = substituteExpression(entry.label, values))
                        }
                    },
                ),
            )

            is BlockDefinition -> statement.copy(
                body = Block(substitute(statement.body.statements, values)),
            )

            is MatchStatement -> statement.copy(
                subject = substituteExpression(statement.subject, values),
                arms = statement.arms.map { arm ->
                    arm.copy(
                        body = when (val body = arm.body) {
                            is BlockBody -> body.copy(block = Block(substitute(body.block.statements, values)))
                            is SingleStatement -> body.copy(
                                statement = substituteStatement(body.statement, values),
                            )
                        },
                    )
                },
            )

            is ValidateStatement -> statement.copy(
                constraints = statement.constraints.map { validation ->
                    validation.copy(constraint = substituteConstraint(validation.constraint, values))
                },
            )

            is TextStatement -> statement
            is OutputStatement -> statement

            is ActionStatement -> statement.copy(
                body = Block(substitute(statement.body.statements, values)),
            )

            is SourceStatement -> statement.copy(
                body = Block(substitute(statement.body.statements, values)),
            )

            is RelationStatement -> statement.copy(
                equations = statement.equations.map { equation ->
                    equation.copy(value = substituteExpression(equation.value, values))
                },
            )

            is DirectiveStatement -> when (val directive = statement.directive) {
                is IncludeDirective -> statement.copy(
                    directive = directive.copy(
                        arguments = directive.arguments.map { argument ->
                            argument.copy(value = substituteExpression(argument.value, values))
                        },
                    ),
                )

                else -> statement
            }

            is ParameterStatement -> statement
        }

    private fun substituteConstraint(constraint: Constraint, values: Map<String, Expression>): Constraint =
        when (constraint) {
            is SimpleConstraint -> constraint.copy(guard = constraint.guard?.let { substituteExpression(it, values) })
            is ValueConstraint -> constraint.copy(
                value = substituteExpression(constraint.value, values),
                guard = constraint.guard?.let { substituteExpression(it, values) },
            )

            is ListConstraint -> constraint.copy(
                values = constraint.values.map { substituteExpression(it, values) },
                guard = constraint.guard?.let { substituteExpression(it, values) },
            )

            is PathConstraint -> constraint.copy(
                guard = constraint.guard?.let { substituteExpression(it, values) },
            )

            is CrossConstraint -> constraint.copy(
                guard = constraint.guard?.let { substituteExpression(it, values) },
            )
        }

    private fun substituteExpression(expression: Expression, values: Map<String, Expression>): Expression =
        when (expression) {
            is ReferenceExpression -> {
                val name = expression.path.singleOrNull()
                if (name != null) values[name] ?: expression else expression
            }

            is LiteralExpression -> expression
            is RuntimeExpression -> expression
            is SelfExpression -> expression

            is CallExpression -> expression.copy(args = expression.args.map { substituteExpression(it, values) })
            is SelectorExpression -> expression.copy(target = substituteExpression(expression.target, values))
            is WildcardExpression -> expression.copy(target = substituteExpression(expression.target, values))
            is IndexExpression -> expression.copy(
                target = substituteExpression(expression.target, values),
                index = substituteExpression(expression.index, values),
            )

            is UnaryExpression -> expression.copy(operand = substituteExpression(expression.operand, values))
            is BinaryExpression -> expression.copy(
                left = substituteExpression(expression.left, values),
                right = substituteExpression(expression.right, values),
            )

            is LogicalExpression -> expression.copy(
                left = substituteExpression(expression.left, values),
                right = substituteExpression(expression.right, values),
            )

            is AbsenceTestExpression -> expression.copy(subject = substituteExpression(expression.subject, values))
            is IsLiteralExpression -> expression.copy(subject = substituteExpression(expression.subject, values))
            is BetweenExpression -> expression.copy(
                subject = substituteExpression(expression.subject, values),
                lower = substituteExpression(expression.lower, values),
                upper = substituteExpression(expression.upper, values),
            )

            is MatchesExpression -> expression.copy(
                subject = substituteExpression(expression.subject, values),
                pattern = substituteExpression(expression.pattern, values),
            )

            is TernaryExpression -> expression.copy(
                condition = substituteExpression(expression.condition, values),
                then = substituteExpression(expression.then, values),
                otherwise = substituteExpression(expression.otherwise, values),
            )

            is ConditionalExpression -> expression.copy(
                condition = substituteExpression(expression.condition, values),
                then = substituteExpression(expression.then, values),
                otherwise = substituteExpression(expression.otherwise, values),
            )

            is ArrayExpression -> expression.copy(items = expression.items.map { substituteExpression(it, values) })
            is ObjectExpression -> expression.copy(
                entries = expression.entries.map { entry ->
                    entry.copy(value = substituteExpression(entry.value, values))
                },
            )

            is ComprehensionExpression -> expression.copy(
                source = substituteExpression(expression.source, values),
                body = substituteExpression(expression.body, values),
                accumulator = expression.accumulator?.let { substituteExpression(it, values) },
            )
        }

    /** The expressions a statement holds directly. */
    private fun expressionsOf(statement: Statement): List<Expression> = when (statement) {
        is Attribute -> listOf(statement.value)
        is TypedAttribute -> emptyList()
        is OptionsAttribute -> statement.options.entries.mapNotNull { entry ->
            (entry as? ComputedOption)?.label
        }

        is BlockDefinition -> statement.body.statements.flatMap(::expressionsOf)
        is MatchStatement -> listOf(statement.subject) + statement.arms.flatMap { arm ->
            when (val body = arm.body) {
                is BlockBody -> body.block.statements.flatMap(::expressionsOf)
                is SingleStatement -> expressionsOf(body.statement)
            }
        }

        is ValidateStatement -> statement.constraints.flatMap { validation ->
            when (val constraint = validation.constraint) {
                is SimpleConstraint -> listOfNotNull(constraint.guard)
                is ValueConstraint -> listOf(constraint.value) + listOfNotNull(constraint.guard)
                is ListConstraint -> constraint.values + listOfNotNull(constraint.guard)
                is PathConstraint -> listOfNotNull(constraint.guard)
                is CrossConstraint -> listOfNotNull(constraint.guard)
            }
        }

        is TextStatement -> emptyList()
        is OutputStatement -> emptyList()
        is ActionStatement -> statement.body.statements.flatMap(::expressionsOf)
        is SourceStatement -> statement.body.statements.flatMap(::expressionsOf)
        is RelationStatement -> statement.equations.map { it.value }
        is DirectiveStatement -> emptyList()
        is ParameterStatement -> listOfNotNull(statement.value)
    }

    /** The expressions an expression holds directly. */
    private fun children(expression: Expression): List<Expression> = when (expression) {
        is LiteralExpression -> emptyList()
        is ReferenceExpression -> emptyList()
        is RuntimeExpression -> emptyList()
        is SelfExpression -> emptyList()
        is CallExpression -> expression.args
        is SelectorExpression -> listOf(expression.target)
        is WildcardExpression -> listOf(expression.target)
        is IndexExpression -> listOf(expression.target, expression.index)
        is UnaryExpression -> listOf(expression.operand)
        is BinaryExpression -> listOf(expression.left, expression.right)
        is LogicalExpression -> listOf(expression.left, expression.right)
        is AbsenceTestExpression -> listOf(expression.subject)
        is IsLiteralExpression -> listOf(expression.subject)
        is BetweenExpression -> listOf(expression.subject, expression.lower, expression.upper)
        is MatchesExpression -> listOf(expression.subject, expression.pattern)
        is TernaryExpression -> listOf(expression.condition, expression.then, expression.otherwise)
        is ConditionalExpression -> listOf(expression.condition, expression.then, expression.otherwise)
        is ArrayExpression -> expression.items
        is ObjectExpression -> expression.entries.map { it.value }
        is ComprehensionExpression -> listOfNotNull(expression.source, expression.body, expression.accumulator)
    }
}
