package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 12

    const val SPEC_SHA256: String = "0ceb6c2401bbaf62ad0a5f151053cd31717476c8f9971e862653bcb4d705001a"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "2126f544631f174acde1fbcc546cae304e3335d263948a196e9b5e49ade60384"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "646c39b40bb0c91f229be59aade4f519c85c3b1f"
}
