package io.trugraph.formscript

/**
 * The revision of the FormScript specification this runtime is written against.
 *
 * The pin is a constant rather than a dependency on purpose: a second implementation
 * is judged against the words of one revision of the specification, and the revision
 * moves only when the implementation moves with it.
 */
object SpecPin {
    const val SPEC_REVISION: Int = 16

    const val SPEC_SHA256: String = "8aba3b906bf7df553bb95c108e675d2655fe593842d590300411951a6c3b23d8"

    /** The SHA-256 of the fixture manifest, which in turn names the specification file. */
    const val FIXTURES_MANIFEST_SHA256: String = "afeb6b74f15080b23e5a726211f0ee7617526c7697ba4c6617e7fa969947810b"

    const val FORMSCRIPT_REPOSITORY: String = "bazokhan/formscript"

    const val FORMSCRIPT_COMMIT: String = "fe81f37e229d074b510a5a487ec4401ce4e04dcb"
}
