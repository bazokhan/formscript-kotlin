package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 26

    const val SPEC_SHA256: String = "dc4eecf756243e0a1fecf0d99ebd46610049ba1aa6fe41d859c2eec4eab478e7"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "76ff321ee808c4baab1b8c62497ec108f3ca60ca210e854e2d706a6318e78ed6"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "35c8477c9fbd97b6d943e48b927e76c05fb96c00"
}
