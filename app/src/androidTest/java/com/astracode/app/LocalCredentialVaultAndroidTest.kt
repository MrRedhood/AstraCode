package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class LocalCredentialVaultAndroidTest{
    @Test fun actualEncryptedCredentialStorageIsWorkspaceScopedAndNoPlaintext(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id="credential-fixture-"+UUID.randomUUID()
        val otherId="credential-other-"+UUID.randomUUID()
        val records=ProjectRecords(context,id)
        val other=ProjectRecords(context,otherId)
        val secret="fixture-private-"+"x".repeat(40)
        try{
            val local=LocalCredentialVault(records)
            local.put("backend",secret)
            local.put("secondary","fixture-secret2")
            assertEquals(listOf("backend","secondary"),local.aliases())
            val path=File(context.noBackupFilesDir,"project-history/"+contentId(id.toByteArray())+"/"+localCredentialSlot)
            assertTrue(path.isFile)
            assertFalse(path.readBytes().toString(Charsets.ISO_8859_1).contains(secret))
            val reopened=LocalCredentialVault(ProjectRecords(context,id))
            assertEquals(secret,reopened.get("backend"))
            assertTrue(LocalCredentialVault(other).aliases().isEmpty())
            assertTrue(runCatching{LocalCredentialVault(other).get("backend")}.isFailure)
            assertTrue(runCatching{reopened.put("backend","replace-without-review")}.isFailure)
            reopened.remove("backend")
            assertEquals(listOf("secondary"),reopened.aliases())
            assertEquals("fixture-secret2",reopened.get("secondary"))
        }finally{records.save(localCredentialSlot,emptyMap());other.save(localCredentialSlot,emptyMap())}
    }
}
