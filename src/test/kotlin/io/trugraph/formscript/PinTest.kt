package io.trugraph.formscript

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files

class PinTest {

    @Test
    fun `the manifest names the revision of the specification this runtime is written against`() {
        val fixtures = Fixtures.load()
        assertEquals(SpecPin.SPEC_REVISION, fixtures.manifest.specRevision)
        assertEquals(SpecPin.SPEC_SHA256, fixtures.manifest.specSha256)
    }

    @Test
    fun `the specification file on disk is the one that was pinned`() {
        val spec = Fixtures.load().specFile
        assertNotNull(spec, "the specification file was not found; set -Dformscript.spec.file")
        val digest = Fixtures.sha256(Files.readAllBytes(spec!!))
        assertEquals(SpecPin.SPEC_SHA256, digest, "the specification file is not the pinned revision")
    }

    @Test
    fun `every fixture file matches the SHA-256 in the manifest`() {
        val fixtures = Fixtures.load()
        assertTrue(fixtures.manifest.files.isNotEmpty(), "the manifest lists no files")
        for (file in fixtures.manifest.files) {
            val path = fixtures.directory.resolve(file.path.substringAfterLast('/'))
            assertTrue(Files.isRegularFile(path), "the fixture `${file.path}` is missing")
            assertEquals(file.sha256, Fixtures.sha256(Files.readAllBytes(path)))
        }
    }
}
