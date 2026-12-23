package com.astracode.app.storage

import com.astracode.filesystem.FileManagementSystem
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class EncryptedProjectBackupTest {
    private val pass = "fixture-long-passphrase".toCharArray()

    @Test fun roundTripAndExclusions() {
        val root = Files.createTempDirectory("astra-backup")
        try {
            FileManagementSystem(root).use { storage ->
                storage.createDirectory("src")
                storage.createDirectory(".git")
                val bytes = byteArrayOf(0, 1, 2, -1)
                storage.writeBytes("src/binary.bin", bytes)
                storage.writeText("src/Main.kt", "fun main() = Unit")
                storage.writeText(".git/config", "not included")
                storage.writeText("release.jks", "not included")
                val backup = EncryptedProjectBackup.create(storage, pass)
                assertEquals(2, backup.files)
                assertEquals(2, backup.skipped)
                val other = EncryptedProjectBackup.create(storage, pass)
                assertFalse(backup.encrypted.contentEquals(other.encrypted))
                assertFalse(String(backup.encrypted, Charsets.ISO_8859_1).contains("fun main()"))
                val files = EncryptedProjectBackup.restore(storage, backup.encrypted, pass, "restored")
                assertEquals(2, files.size)
                assertArrayEquals(bytes, storage.readBytes("restored/src/binary.bin"))
                assertEquals("fun main() = Unit", storage.readText("restored/src/Main.kt").text)
                assertFalse(storage.exists("restored/.git"))
                assertFalse(storage.exists("restored/release.jks"))
                assertTrue(storage.exists("src/binary.bin"))
                assertTrue(runCatching { EncryptedProjectBackup.restore(storage, backup.encrypted, pass, "restored") }.isFailure)
                assertArrayEquals(bytes, storage.readBytes("restored/src/binary.bin"))
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun tamperingWrongPassphraseAndTraversalNeverCreateDestination() {
        val root = Files.createTempDirectory("astra-backup-auth")
        try {
            FileManagementSystem(root).use { storage ->
                storage.writeText("source.txt", "source")
                val bundle = EncryptedProjectBackup.create(storage, pass).encrypted
                assertTrue(runCatching {
                    EncryptedProjectBackup.restore(storage, bundle, "wrong-long-passphrase".toCharArray(), "wrong")
                }.isFailure)
                assertFalse(storage.exists("wrong"))
                val corrupted = bundle.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
                assertTrue(runCatching { EncryptedProjectBackup.restore(storage, corrupted, pass, "tampered") }.isFailure)
                assertFalse(storage.exists("tampered"))
                val archive = ByteArrayOutputStream()
                ZipOutputStream(archive).use {
                    it.putNextEntry(ZipEntry("valid.txt")); it.write(byteArrayOf(1)); it.closeEntry()
                    it.putNextEntry(ZipEntry("../escape.txt")); it.write(byteArrayOf(2)); it.closeEntry()
                }
                val hostile = EncryptedProjectBackup.seal(archive.toByteArray(), pass)
                assertTrue(runCatching { EncryptedProjectBackup.restore(storage, hostile, pass, "hostile") }.isFailure)
                assertFalse(storage.exists("hostile"))
                assertFalse(storage.exists("escape.txt"))
                assertEquals("source", storage.readText("source.txt").text)
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun cancelledExtractionRollsBack() {
        val root = Files.createTempDirectory("astra-backup-cancel")
        try {
            FileManagementSystem(root).use { storage ->
                storage.writeText("source.txt", "source")
                val bundle = EncryptedProjectBackup.create(storage, pass).encrypted
                var checks = 0
                assertTrue(runCatching {
                    EncryptedProjectBackup.restore(storage, bundle, pass, "cancelled") {
                        if (++checks == 4) throw java.util.concurrent.CancellationException("fixture")
                    }
                }.isFailure)
                assertFalse(storage.exists("cancelled"))
            }
        } finally { root.toFile().deleteRecursively() }
    }
}
