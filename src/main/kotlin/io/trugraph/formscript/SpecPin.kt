package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 19

    const val SPEC_SHA256: String = "4b09eeb06041096e5990899e037dbb37d41457e8518a0e607373a85e063d4f51"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "667b9f839fabb1dfb317a0b76823ec571d59b86f5e859b7f519d263593894f16"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "5bd9d867e3fe0acbbfef082a22e01f7ab72c99c0"
}
