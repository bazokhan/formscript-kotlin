package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 25

    const val SPEC_SHA256: String = "ceee62898151762693fd7450f342f3cb199b448605261fa5ea036fc8dec25eb7"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "39467404a985af96827121a3a7890b80794fc4b1bf6e978b5c736f7f5b2be655"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "0772ae2323ccc26db60ed9135ddeecb9241b071d"
}
