package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 23

    const val SPEC_SHA256: String = "781def3b5ec3dfa7c16ff44d0a277ea83ef6183957bf65dcfd8c85355c0a04a0"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "5ebba2050948debeaf0634869c65d972274e6b4f9146a3dd7abc42896a0b3fb2"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "45540970f32be4c7c43e4fce0b0a99d920266613"
}
