package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 22

    const val SPEC_SHA256: String = "0b40a4687949746f708a48acd82dcabc7a02db1e2bd2c88887469b4e7e4c6c08"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "f81080153439cc952ea215a09a5d99ce5142ef32f75ef9aa24dd46651fa5636c"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "26b01195153ddcc61917ef0819b1f1e23f9f9fcb"
}
