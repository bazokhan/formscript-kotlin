package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 18

    const val SPEC_SHA256: String = "bccac3cd857fff2b4ac4312bb2f7f8e386642f84888d9b03a1ec0be01a5d73dc"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "f2fce7e5fe3720517463d659b48f172550c0c88f4d030f7c5a84827065484947"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "5412acab50dfa369bd51fd0549f2fc00c13d55ba"
}
