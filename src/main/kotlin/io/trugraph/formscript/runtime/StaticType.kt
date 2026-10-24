package io.trugraph.formscript.runtime

/** The names of the types §5.1 lists. */
enum class TypeName {
    ANY,
    STRING,
    NUMBER,
    INTEGER,
    BOOLEAN,
    DATE,
    DATETIME,
    DURATION,
    ENUM,
    ARRAY,
    OBJECT,
    FILE,
    SIGNATURE,
    LOCATION,
    GEO,
    DISPLAY,
}

/** A static type. `any` is the type of everything the checker cannot pin down. */
data class StaticType(
    val name: TypeName,
    val element: StaticType? = null,
    /** The members of an object type. */
    val members: Map<String, StaticType> = emptyMap(),
) {
    /** Whether the type is pinned down; `any` is not (Spec-5.21). */
    val isKnown: Boolean get() = name != TypeName.ANY

    companion object {
        val ANY = StaticType(TypeName.ANY)
        val STRING = StaticType(TypeName.STRING)
        val NUMBER = StaticType(TypeName.NUMBER)
        val INTEGER = StaticType(TypeName.INTEGER)
        val BOOLEAN = StaticType(TypeName.BOOLEAN)
        val DATE = StaticType(TypeName.DATE)
        val DATETIME = StaticType(TypeName.DATETIME)
        val DURATION = StaticType(TypeName.DURATION)
        val ARRAY = StaticType(TypeName.ARRAY)
        val OBJECT = StaticType(TypeName.OBJECT)
        val DISPLAY = StaticType(TypeName.DISPLAY)

        fun arrayOf(element: StaticType) = StaticType(TypeName.ARRAY, element)
    }
}

/**
 * Whether a value of type `from` may be used where `to` is expected.
 *
 * `any` is assignable to everything and everything is assignable to `any`
 * (Spec-5.21). The only proper subtype relations are the two of Spec-5.1.
 */
fun isAssignable(from: StaticType, to: StaticType): Boolean = when {
    from.name == TypeName.ANY -> true
    to.name == TypeName.ANY -> true
    from.name == to.name -> true
    from.name == TypeName.INTEGER && to.name == TypeName.NUMBER -> true
    from.name == TypeName.STRING && to.name == TypeName.DISPLAY -> true
    else -> false
}

fun isNumeric(type: StaticType): Boolean =
    type.name == TypeName.INTEGER || type.name == TypeName.NUMBER

fun isTextual(type: StaticType): Boolean =
    type.name == TypeName.STRING || type.name == TypeName.DISPLAY

fun isTemporal(type: StaticType): Boolean =
    type.name == TypeName.DATE || type.name == TypeName.DATETIME || type.name == TypeName.DURATION

/** A human-readable name for a type, for a diagnostic. */
fun describeType(type: StaticType): String = when (type.name) {
    TypeName.ARRAY -> type.element?.let { "array of ${describeType(it)}" } ?: "array"
    else -> type.name.name.lowercase()
}
