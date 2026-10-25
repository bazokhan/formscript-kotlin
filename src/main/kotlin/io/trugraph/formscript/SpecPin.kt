package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 15

    const val SPEC_SHA256: String = "c5117c13944984585ed83ecc1c96dc3c1cf073c146b23fddeca551de74a2d679"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "affe226e982e55b395752ca9c525bab5bcda5b6a6c52fb80ed13a55e9efb0b6b"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "12c083c22c67d90eba1a5a9e1ec3c8cfc4734623"
}
