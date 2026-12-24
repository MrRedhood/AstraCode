package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
class ProtectedWorkspaceAndroidTest{
    @Test fun encryptedWorkingDocumentIsolatedWithStaleCheckAndNoAutomaticExport(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id="protected-workspace-"+UUID.randomUUID()
        val records=ProjectRecords(context,id)
        try{
            val a=ProtectedTextWorkspace(records);a.create(mapOf("src/Test.kt" to "fun test()=1"))
            val original=a.read("src/Test.kt")
            a.save("src/Test.kt",original,"fun test()=2")
            val reopened=ProtectedTextWorkspace(ProjectRecords(context,id))
            assertEquals("fun test()=2",reopened.read("src/Test.kt"))
            assertTrue(runCatching{a.save("src/Test.kt",original,"stale")}.isFailure)
            val disk=File(context.noBackupFilesDir,"project-history/"+contentId(id.toByteArray())+"/"+protectedWorkspaceSlot)
            assertFalse(disk.readBytes().toString(Charsets.ISO_8859_1).contains("fun test()=2"))
            assertEquals(mapOf("newfolder/src/Test.kt" to "fun test()=2"),reopened.plainExport("newfolder"))
            reopened.save("protected.txt",null,"ghp_"+"x".repeat(40))
            assertTrue(runCatching{reopened.plainExport("newfolder")}.isFailure)
            assertEquals(2,reopened.paths().size)
            assertTrue(runCatching{reopened.save("../outside.kt",null,"test")}.isFailure)
        }finally{records.save(protectedWorkspaceSlot,emptyMap())}
    }
}
