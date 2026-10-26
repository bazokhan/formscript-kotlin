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
    const val FIXTURES_MANIFEST_SHA256: String = "4f37aefc23e1c03d10a5bd84a71621d53a076aa30ff86a55f877d6ce46ec01d0"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "71723087be3f63eec856f9f5048ccaea581d7700"
}
