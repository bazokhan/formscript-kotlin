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
    const val FIXTURES_MANIFEST_SHA256: String = "61661ec2aeca6aedbb195e5bcf7310ec832ede099470545248e298b4f7281119"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "a663dd7cf8c8fbf62e3daea26391697965c63ced"
}
