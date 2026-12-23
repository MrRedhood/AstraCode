package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class VaultHistoryAndroidTest {
    @Test fun encryptedCaptureSingleFileRestoreAndStaleRejection()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id="vault-test-"+UUID.randomUUID()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"vault-fixture").toFile()
        val prefs=context.getSharedPreferences("vault-fixture",Context.MODE_PRIVATE)
        val records=ProjectRecords(context,id)
        val old="fun value() = 123456789"
        try {
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("a.kt",old)
                storage.writeText("b.kt","fun b()=3")
                ChatPermissions(AccessLevel.FULL).save(prefs,id)
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex())
                run.latest={ChatAccess(null,root.path,{error("Unexpected tool")},{})}
                run.load()
                records.save(vaultRollingSlot,appendVaultVersion(emptyMap(),run.readSources(),100L))
                val encrypted=File(context.noBackupFilesDir,"project-history/"+contentId(id.toByteArray())+"/"+vaultRollingSlot)
                assertTrue(encrypted.isFile)
                assertFalse(encrypted.readBytes().toString(Charsets.ISO_8859_1).contains(old))
                val reopened=decodeVaultHistory(ProjectRecords(context,id).read(vaultRollingSlot)).single()
                assertEquals(old,reopened.sources["a.kt"])
                storage.writeText("a.kt","fun value()=2")
                val stale=requireNotNull(vaultVersionRestore("a.kt",projectText(storage,"a.kt"),reopened))
                storage.writeText("a.kt","fun value()=4")
                run.checkpoint()
                assertTrue(runCatching{run.applyBatch(listOf(stale),true)}.isFailure)
                assertEquals("fun value()=4",projectText(storage,"a.kt"))
                assertEquals("fun b()=3",projectText(storage,"b.kt"))
                assertTrue(records.read("pending").isEmpty())
                val reviewed=requireNotNull(vaultVersionRestore("a.kt",projectText(storage,"a.kt"),reopened))
                run.checkpoint()
                run.applyBatch(listOf(reviewed),true)
                assertEquals(old,projectText(storage,"a.kt"))
                assertEquals("fun b()=3",projectText(storage,"b.kt"))
                assertTrue(records.read("pending").isEmpty())
            }
        } finally {
            records.save(vaultRollingSlot,emptyMap())
            records.save("checkpoint",emptyMap())
            records.save("pending",emptyMap())
            prefs.edit().clear().apply()
            root.deleteRecursively()
        }
    }
}
