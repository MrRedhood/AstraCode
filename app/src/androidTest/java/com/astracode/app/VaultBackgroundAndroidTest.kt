package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VaultBackgroundAndroidTest{
    @Test fun jobContractAndActualBackgroundCapturePermissionRevocation()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id="background-vault-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences("background-vault-fixture",Context.MODE_PRIVATE)
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"background-vault").toFile().canonicalFile
        val records=ProjectRecords(context,id)
        try{
            val info=vaultBackgroundInfo(context,15)
            assertTrue(info.isPeriodic);assertTrue(info.isRequireBatteryNotLow);assertTrue(info.isRequireStorageNotLow)
            assertEquals(15L*60*1000,info.intervalMillis)
            assertFalse(info.isPersisted)
            FileManagementSystem(root.toPath()).use{storage->storage.writeText("source.kt","fun test()=1")}
            prefs.edit().putStringSet("chat-tools-"+id,setOf(ChatTool.READ.name)).commit()
            records.save(vaultBackgroundSlot,mapOf("minutes" to "15"))
            assertEquals("Captured",runBackgroundVaultBackup(context,root,id,prefs))
            assertEquals("fun test()=1",decodeVaultHistory(records.read(vaultRollingSlot)).single().sources["source.kt"])
            prefs.edit().putStringSet("chat-tools-"+id,emptySet()).commit()
            assertEquals("Permission revoked",runBackgroundVaultBackup(context,root,id,prefs))
            assertEquals("0",records.read(vaultBackgroundSlot)["minutes"])
            assertEquals(1,decodeVaultHistory(records.read(vaultRollingSlot)).size)
        }finally{
            records.save(vaultBackgroundSlot,emptyMap());records.save(vaultRollingSlot,emptyMap())
            prefs.edit().clear().apply();root.deleteRecursively()
        }
    }
}
