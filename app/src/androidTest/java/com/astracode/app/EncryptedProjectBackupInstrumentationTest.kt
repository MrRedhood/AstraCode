package com.astracode.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import com.astracode.app.storage.EncryptedProjectBackup
import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class EncryptedProjectBackupInstrumentationTest {
    @Test fun androidCryptoRoundTripAuthenticatesBeforeWriting() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "encrypted-backup-")
        val pass = "android-fixture-long-password".toCharArray()
        try {
            FileManagementSystem(root).use { storage ->
                storage.writeBytes("Project.bin", byteArrayOf(1, 0, -1))
                val encrypted = EncryptedProjectBackup.create(storage, pass).encrypted
                val invalid = encrypted.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 8).toByte() }
                assertTrue(runCatching { EncryptedProjectBackup.restore(storage, invalid, pass, "invalid") }.isFailure)
                assertFalse(storage.exists("invalid"))
                assertEquals(listOf("restored/Project.bin"), EncryptedProjectBackup.restore(storage, encrypted, pass, "restored"))
                assertArrayEquals(byteArrayOf(1, 0, -1), storage.readBytes("restored/Project.bin"))
            }
        } finally {
            pass.fill('\u0000')
            root.toFile().deleteRecursively()
        }
    }
}
