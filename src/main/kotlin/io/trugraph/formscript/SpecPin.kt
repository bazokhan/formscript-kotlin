package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 11

    const val SPEC_SHA256: String = "25b23bf8450effd9db15687781bad6b6453ef74ed8472d48c5e05711a9ed6e95"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "02f2796fe1d302377801c7eb5c83909f1214ecf47cecf23f543ca07f823fa676"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "9ad2689832e0db68a6546e09af791ad46aeb17a3"
}
