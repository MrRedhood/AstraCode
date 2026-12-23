package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationStore
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ProductionTaskUiTest {
    @Test fun externalIssueTaskDeduplicatesAndRetainsExistingCompletionAcrossReopen() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace=UUID.randomUUID().toString()
        val other=UUID.randomUUID().toString()
        val key="a".repeat(64)
        val first=AiConversationStore(context).use{store->
            val saved=store.saveExternalWorkspaceTask(workspace,key,"Production issue APP-99")
            assertTrue(saved.second);assertTrue(store.setWorkspaceTaskCompleted(workspace,saved.first.id,true))
            saved.first
        }
        AiConversationStore(context).use{store->
            try {
                val duplicate=store.saveExternalWorkspaceTask(workspace,key,"Different note must not overwrite")
                assertFalse(duplicate.second);assertEquals(first.id,duplicate.first.id)
                assertTrue(duplicate.first.completed);assertEquals(first.body,duplicate.first.body)
                val independent=store.saveExternalWorkspaceTask(other,key,"Other project")
                assertTrue(independent.second);assertNotEquals(first.id,independent.first.id)
                assertEquals(1,store.loadWorkspaceTasks(workspace).size)
            }finally{
                store.loadWorkspaceTasks(workspace).forEach{store.deleteWorkspaceTask(workspace,it.id)}
                store.loadWorkspaceTasks(other).forEach{store.deleteWorkspaceTask(other,it.id)}
            }
        }
    }
}
