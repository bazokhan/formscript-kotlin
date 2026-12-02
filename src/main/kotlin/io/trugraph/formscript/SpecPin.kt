package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 27

    const val SPEC_SHA256: String = "4a145f7a561fa30e8740befa6b77b6f5aafd11251fbdccbc755c7d897a5d1b8f"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "1a4faa1d5bc44f459383a0844cfad9ebd1d64f851e9d5ae23884fbffb0f74a42"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "a22bed53e6853bdd94dae19c84b4639c83200067"
}
