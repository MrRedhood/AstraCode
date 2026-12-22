package com.astracode.app

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhoneBuildArchiveTest {
    @get:Rule val files = TemporaryFolder()

    private fun write(vararg contents: Pair<String, String>): File = files.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            contents.forEach { (path, value) ->
                val bytes = value.encodeToByteArray()
                val entry = ZipEntry(path).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    compressedSize = size
                    crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    @Test
    fun completeStandaloneAndBundlePayloadsPass() = runBlocking {
        verifyReturnedBuildArchive(write("AndroidManifest.xml" to "manifest", "classes.dex" to "dex"), "apk")
        verifyReturnedBuildArchive(write("base/manifest/AndroidManifest.xml" to "manifest", "BundleConfig.pb" to "config"), "aab")
    }

    @Test
    fun rejectsCorruptedPayloadEvenThoughCentralDirectoryAndManifestRemainReadable() = runBlocking {
        val payload = "exclusive synthetic payload bytes"
        val apk = write("AndroidManifest.xml" to "manifest", "assets/test.bin" to payload)
        val bytes = apk.readBytes()
        val where = bytes.toString(Charsets.ISO_8859_1).indexOf(payload)
        assertTrue(where >= 0)
        bytes[where] = (bytes[where].toInt() xor 1).toByte()
        apk.writeBytes(bytes)
        ZipFile(apk).use { assertTrue(it.getEntry("AndroidManifest.xml") != null) }
        val failure = runCatching { verifyReturnedBuildArchive(apk, "apk") }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("integrity"))
    }

    @Test
    fun rejectsMissingOrEmptyManifest() = runBlocking {
        assertTrue(runCatching {
            verifyReturnedBuildArchive(write("classes.dex" to "dex"), "apk")
        }.exceptionOrNull()?.message.orEmpty().contains("Missing"))
        assertTrue(runCatching {
            verifyReturnedBuildArchive(write("AndroidManifest.xml" to ""), "apk")
        }.exceptionOrNull()?.message.orEmpty().contains("Invalid"))
        assertTrue(runCatching {
            verifyReturnedBuildArchive(write("base/manifest/AndroidManifest.xml" to "manifest"), "aab")
        }.exceptionOrNull()?.message.orEmpty().contains("Missing"))
    }
}
