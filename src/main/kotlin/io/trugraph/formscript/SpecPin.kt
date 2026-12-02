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
    const val FIXTURES_MANIFEST_SHA256: String = "1eaef5c74bfe5d81bf4d0d186c70ada4f5e5b686fe5dfcc095aa2b7758b86b3a"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "e046d5794f8b6d07c2d34adc54f65fd0943025bd"
}
