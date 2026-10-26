package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 24

    const val SPEC_SHA256: String = "d6de9fba74e7d28a1a3b2cb9c6bb482a88ae4f38e579a8243363771a26714a0d"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "b22d13e6427396ddc055142d576482386b047bc9d59583c9c4bc4741534670cf"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "4b2cb880fcfaf69ad855cc2a0581370ba54b8719"
}
