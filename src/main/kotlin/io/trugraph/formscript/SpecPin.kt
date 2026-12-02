package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 28

    const val SPEC_SHA256: String = "055571bdffbb90df9640b90c48c7f9cad81dd946ddc4b959089c2e1cb605b370"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "b7c5fca95a9d0b2c7024e1189a02aa87ac3f682eb7d677453d1722cd343914af"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "eaff3a3b113da617475c57e8894b75902c03168b"
}
