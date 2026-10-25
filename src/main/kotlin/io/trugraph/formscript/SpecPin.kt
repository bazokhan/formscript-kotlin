package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 20

    const val SPEC_SHA256: String = "e332de746c0f167dbb77bd9c437d2356f62fd831f150e124214cdd72ae9b292e"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "6400f7f4dad8230c42bc0382ed4efb6641babb8724550ded0a4b41ce1fc64c2b"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "1ba14eed9be0adfadfd3e597672746f266aec347"
}
