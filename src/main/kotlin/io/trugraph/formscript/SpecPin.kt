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
    const val FIXTURES_MANIFEST_SHA256: String = "9f8419b099cc46dece181db9c747c9ba2556056aa4fee69023028d2c82fc992e"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "2243ebcb7751e574b93c67daa672634baf85de3b"
}
