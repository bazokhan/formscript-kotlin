package io.trugraph.formscript.analysis

import io.trugraph.formscript.ast.AnyType
import io.trugraph.formscript.ast.ArrayType
import io.trugraph.formscript.ast.EnumType
import io.trugraph.formscript.ast.FileType
import io.trugraph.formscript.ast.ObjectType
import io.trugraph.formscript.ast.ScalarType
import io.trugraph.formscript.ast.TypeReference
import io.trugraph.formscript.runtime.StaticType
import io.trugraph.formscript.runtime.TypeName

/**
 * The static type a type reference declares (Spec-5.1).
 *
 * The types the checker cannot yet describe — `file`, `signature`, `location` and
 * `geo` — are left as `any`, so a document that uses them is not rejected for a type
 * the checker does not model.
 */
fun typeOfReference(reference: TypeReference?): StaticType? = when (reference) {
    null -> null
    is AnyType -> StaticType.ANY
    is ScalarType -> when (reference.name) {
        "string" -> StaticType.STRING
        "number" -> StaticType.NUMBER
        "integer" -> StaticType.INTEGER
        "boolean" -> StaticType.BOOLEAN
        "date" -> StaticType.DATE
        "datetime" -> StaticType.DATETIME
        "duration" -> StaticType.DURATION
        else -> null
    }
    is EnumType -> StaticType(TypeName.ENUM)
    is FileType -> null
    is ObjectType -> StaticType(
        TypeName.OBJECT,
        members = reference.members.associate { member ->
            member.name to (typeOfReference(member.type) ?: StaticType.ANY)
        },
    )
    is ArrayType -> StaticType.arrayOf(typeOfReference(reference.element) ?: StaticType.ANY)
}
