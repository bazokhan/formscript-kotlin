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
    const val FIXTURES_MANIFEST_SHA256: String = "942d9ef427d6f2e6b08c5758f7d9087f4fd48609de06bb96eb309bf5a666a78e"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "4125fb1cff4cc6b6335e437a4a259264166a9dc4"
}
