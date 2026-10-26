package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 21

    const val SPEC_SHA256: String = "47eecf0b7c000fd841c10b13f1bfaecfa6302e1e265a17535290d832a4dc171f"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "65f2a374bac3c31cb931e31280bb6f9cf9bbdb381c32c31a279c48b1d71ffbcd"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "414783f9db66164731e81e67de136961bda00ca9"
}
