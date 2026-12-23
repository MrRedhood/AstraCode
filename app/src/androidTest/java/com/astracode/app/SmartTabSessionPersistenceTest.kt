package com.astracode.app
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
class SmartTabSessionPersistenceTest{
    @Test fun pathOnlyWorkspaceSessionPersistsWithoutDrafts(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id=UUID.randomUUID().toString()
        val records=ProjectRecords(context,id)
        try{
            val session=SmartTabSession(listOf("b.kt","a.kt"),"a.kt",SmartTabMetadata(setOf("b.kt"),mapOf("a.kt" to "Tests")))
            SmartTabStore.save(records,session)
            assertEquals(session,SmartTabStore.read(ProjectRecords(context,id)))
            assertTrue(SmartTabStore.read(ProjectRecords(context,UUID.randomUUID().toString()))==null)
            assertFalse(session.json().contains("draft"))
        }finally{records.save("smart-tabs",emptyMap())}
    }
}
