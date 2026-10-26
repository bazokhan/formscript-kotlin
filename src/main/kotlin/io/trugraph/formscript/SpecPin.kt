package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 26

    const val SPEC_SHA256: String = "88ef88c256b1bea62eef04b5e8e4eb6cc0f8b9cc1af874022aee74b3ca6c179f"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "d058e4a289bf101cd3651416f2aaa90a01f90871cd3aee12c9175ccbcb61c9cb"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "57c1594e4d9c8fb33f26927074cca46ee35e154c"
}
