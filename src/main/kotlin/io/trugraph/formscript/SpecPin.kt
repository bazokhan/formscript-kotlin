package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 29

    const val SPEC_SHA256: String = "dd01ba38c07e63ffc268791556e24807625081289b3cff61a7d6885dae6423dd"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "2b63083df18b53a8d22472676ac649e026d8e567e358c0d342bfe9b27e44584a"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "8722356044ea56c8ea4f7352523c30d957f5beab"
}
