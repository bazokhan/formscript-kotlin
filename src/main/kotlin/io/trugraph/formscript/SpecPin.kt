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

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "f2fd3ddbb4bddd81a28cbf116fe11286d111e45d"
}
