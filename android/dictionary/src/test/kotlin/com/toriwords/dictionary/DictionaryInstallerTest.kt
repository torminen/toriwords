package com.toriwords.dictionary

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

class DictionaryInstallerTest {
    private val dir = File(Files.createTempDirectory("dict").toFile(), "dictionary")

    private fun manifest(bytes: ByteArray) = DictionaryInstaller.Manifest(
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
        bytes.size.toLong(),
    )

    @Test fun freshInstallCopiesAndRecordsTheHash() {
        val v1 = "v1".toByteArray()
        val file = DictionaryInstaller.install(dir, manifest(v1)) { ByteArrayInputStream(v1) }
        assertArrayEquals(v1, file.readBytes())
        assertEquals(manifest(v1).sha256, File(dir, DictionaryInstaller.HASH_FILE).readText())
        assertFalse(File(dir, "dictionary.sqlite.tmp").exists())
    }

    @Test fun unchangedHashDoesNotCopy() {
        val v1 = "v1".toByteArray()
        DictionaryInstaller.install(dir, manifest(v1)) { ByteArrayInputStream(v1) }
        DictionaryInstaller.install(dir, manifest(v1)) {
            fail("asset opened")
            throw AssertionError()
        }
    }

    @Test fun changedHashReplaces() {
        val v1 = "v1".toByteArray()
        val v2 = "version 2".toByteArray()
        DictionaryInstaller.install(dir, manifest(v1)) { ByteArrayInputStream(v1) }
        val file = DictionaryInstaller.install(dir, manifest(v2)) { ByteArrayInputStream(v2) }
        assertArrayEquals(v2, file.readBytes())
        assertEquals(manifest(v2).sha256, File(dir, DictionaryInstaller.HASH_FILE).readText())
    }

    @Test fun missingFileIsReinstalled() {
        val v1 = "v1".toByteArray()
        DictionaryInstaller.install(dir, manifest(v1)) { ByteArrayInputStream(v1) }.delete()
        assertArrayEquals(v1, DictionaryInstaller.install(dir, manifest(v1)) { ByteArrayInputStream(v1) }.readBytes())
    }

    @Test fun mismatchKeepsTheOldFile() {
        val v1 = "v1".toByteArray()
        DictionaryInstaller.install(dir, manifest(v1)) { ByteArrayInputStream(v1) }
        val v2 = "version 2".toByteArray()
        for (bad in listOf(manifest(v2).copy(size = 1), manifest(v2).copy(sha256 = "0".repeat(64)))) {
            try {
                DictionaryInstaller.install(dir, bad) { ByteArrayInputStream(v2) }
                fail("installed a mismatching asset")
            } catch (_: IOException) {
            }
            assertArrayEquals(v1, File(dir, DictionaryInstaller.FILE).readBytes())
            assertFalse(File(dir, "dictionary.sqlite.tmp").exists())
        }
        assertTrue(File(dir, DictionaryInstaller.HASH_FILE).readText() == manifest(v1).sha256)
    }

    @Test fun manifestParses() {
        assertEquals(DictionaryInstaller.Manifest("ab", 12), DictionaryInstaller.Manifest.parse("""{"sha256":"ab","size":12}"""))
    }
}
