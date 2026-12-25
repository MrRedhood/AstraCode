package com.astracode.app

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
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
    fun quietBuildPublishesLatestProgressAndCancelsQueuedUpdateBeforeFinal() = runBlocking {
        val signals = Channel<Unit>(Channel.CONFLATED)
        val ticks = Channel<Unit>()
        val displayed = Channel<String>(Channel.UNLIMITED)
        var snapshot = "Copying project files…\n"
        val collector = launch {
            collectPhoneBuildLogUpdates(signals, { snapshot },
                { displayed.trySend(it) }, waitForNext = { ticks.receive() })
        }
        try {
            signals.trySend(Unit)
            assertEquals(snapshot, withTimeout(2_000) { displayed.receive() })

            // Two real chunks arrive before the next 250ms publication slot.
            // No later output is needed to flush the newest retained snapshot.
            snapshot += "Building 10%\r"
            signals.trySend(Unit)
            snapshot += "Building 50%\r"
            signals.trySend(Unit)
            assertTrue(displayed.tryReceive().isFailure)
            withTimeout(2_000) { ticks.send(Unit) }
            assertEquals("Copying project files…\nBuilding 10%\nBuilding 50%\n",
                withTimeout(2_000) { displayed.receive() })

            // Simulate the next CRLF wire fragment and build completion whilst
            // another update is delayed. The final snapshot owns the display.
            snapshot += "\nBuild finished\n"
            signals.trySend(Unit)
            signals.close()
            collector.cancelAndJoin()
            assertTrue(displayed.tryReceive().isFailure)
            assertEquals("Copying project files…\nBuilding 10%\nBuilding 50%\nBuild finished\n",
                plainPhoneBuildLog(snapshot))
        } finally {
            signals.close()
            collector.cancelAndJoin()
            ticks.close()
            displayed.close()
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
