package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class ProjectAiRulesUiTest {
    @Test fun savedRulesRejectActualAiBatchAndFullAccessCommandsNeedNewReview() = runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace=UUID.randomUUID().toString()
        val memory=ProjectAiRuleMemory(context,workspace)
        val rules=ProjectAiRules("Keep layers","Keep formatting","Run tests",listOf("Important.kt"),true)
        memory.save(rules)
        assertEquals(rules,ProjectAiRuleMemory(context,workspace).read())
        assertEquals(ProjectAiRules(),ProjectAiRuleMemory(context,workspace+"other").read())
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"project-rules")
        try {
            FileManagementSystem(root).use { storage ->
                storage.writeText("Important.kt","before")
                val prefs=context.getSharedPreferences("project-rules-fixture",Context.MODE_PRIVATE)
                ChatPermissions(AccessLevel.FULL).save(prefs,workspace)
                val run=DevelopmentRun(context,workspace,storage,prefs,ExtensionShelf(context,workspace),Mutex())
                assertTrue(runCatching { run.applyBatch(listOf(Revision("Important.kt","before","after")),true) }.isFailure)
                assertEquals("before",storage.readTextFresh("Important.kt").text)
                var executions=0
                var reviews=0
                val access=ChatAccess(null,root.toString(),{ executions++; "Exit 0\n" },{},commandProtection={true})
                val session=ToolSession(setOf(ChatTool.TERMINAL),"Fixture",access,
                    { _,_,_ -> reviews++; false },{},ChatPermissions(AccessLevel.FULL),{})
                assertNull(session.run(ToolCall(ChatTool.TERMINAL,"echo fixture")))
                assertEquals(1,reviews)
                assertEquals(0,executions)
            }
        } finally { root.toFile().deleteRecursively();memory.save(ProjectAiRules()) }
    }
}
