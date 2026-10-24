package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 14

    const val SPEC_SHA256: String = "bfb22952bc2e746c1c67de55828d58b058cef907ba4242fdc5d1148fd1caae60"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "d62e0d620397261b759f750159beb6e09a0105fdcacd743e48ea047dbac912ea"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "8912f1f247c00a6942f46a60ef36b941b78ae8d9"
}
