package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class TimeMachineUiTest{
    @Test fun realEncryptedSnapshotRestoresNewAlternativeWithoutTouchingOriginal()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="machine-source-"+java.util.UUID.randomUUID()
        val targetId="machine-alternative-"+java.util.UUID.randomUUID()
        val parent=Files.createTempDirectory(context.cacheDir.toPath(),"machine-fixture").toFile().canonicalFile
        val root=File(parent,"original").apply{mkdir()}
        val target=File(parent,"alternative")
        val records=ProjectRecords(context,workspace)
        val prefs=context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
        try{
            FileManagementSystem(root.toPath()).use{files->
                files.writeText("Main.kt","val original = 1")
                files.writeBytes("asset.bin",byteArrayOf(1,2,3,4))
                files.writeText(".env","PRIVATE_VALUE=fixture-local")
                files.writeText("secret-note.txt","-----BEGIN PRIVATE KEY-----\nfixture")
                val design=AstraDesignStore(prefs,workspace)
                design.apply(design[DesignScreen.Editor].copy(zoom=110))
                design.saveDraft(design[DesignScreen.Editor].copy(zoom=120))
                val options=AstraWorkspaceSettings(prefs,workspace)
                options.save(options.options.copy(miniEditorMascot=true,shareArchitectureMemory=true))
                ProjectAiRuleMemory(context,workspace).save(ProjectAiRules("Layers","Format","Tests",listOf("Main.kt"),true))
                records.save("checkpoint",mapOf("Main.kt" to "val checkpoint = 0"))
                records.save("mission",mapOf("phase" to "TESTING"))
                records.save("workbench",mapOf("rules" to "Quality checks","host" to "not inherited"))
                AiConversationStore(context).use{store->
                    val thread=store.createThread(workspace,"Before")
                    store.appendMessage(thread.id,AiConversationRole.USER,"Original request")
                    store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Observed result",activity=listOf(MessageActivity(ActivityKind.READ,"Main.kt",succeeded=true)))
                    val task=store.saveWorkspaceTask(workspace,"Fixture task")
                    store.setWorkspaceTaskCompleted(workspace,task.id,true)
                }
                val entry=createTimeMachineSnapshot(context,workspace,files,records,"Fixture",mapOf("goal" to "Original goal","build" to "build","tests" to "test","running" to "true"))
                assertEquals(2,entry.files)
                assertEquals(2,entry.skipped)
                files.writeText("Main.kt","val changed = 2")
                AiConversationStore(context).use{store->store.appendMessage(store.listThreads(workspace).single().id,AiConversationRole.USER,"Later request")}
                restoreTimeMachineAlternative(context,TimeMachineRestoreRequest(workspace,entry.id,"Alternative"),targetId,target)
                FileManagementSystem(target.toPath()).use{alternative->
                    assertEquals("val original = 1",alternative.readText("Main.kt").text)
                    assertArrayEquals(byteArrayOf(1,2,3,4),File(target,"asset.bin").readBytes())
                    assertFalse(alternative.exists(".env"))
                    assertFalse(alternative.exists("secret-note.txt"))
                }
                assertEquals("val changed = 2",files.readText("Main.kt").text)
                assertTrue(files.exists(".env"))
                assertTrue(files.exists("secret-note.txt"))
                val restoredRecords=ProjectRecords(context,targetId)
                assertEquals("false",restoredRecords.read("run")["running"])
                assertEquals("Original goal",restoredRecords.read("run")["goal"])
                assertTrue(restoredRecords.read("mission").isEmpty())
                assertEquals("TESTING",restoredRecords.read("time-machine-historical-mission")["phase"])
                assertEquals("val checkpoint = 0",restoredRecords.read("checkpoint")["Main.kt"])
                assertNull(restoredRecords.read("workbench")["host"])
                val restoredDesign=AstraDesignStore(prefs,targetId)
                assertEquals(110,restoredDesign[DesignScreen.Editor].zoom)
                assertEquals(120,restoredDesign.draft(DesignScreen.Editor)?.zoom)
                assertFalse(AstraWorkspaceSettings(prefs,targetId).options.shareArchitectureMemory)
                assertTrue(AstraWorkspaceSettings(prefs,targetId).options.miniEditorMascot)
                val restoredRules=ProjectAiRuleMemory(context,targetId).read()
                assertFalse(restoredRules.share);assertEquals(listOf("Main.kt"),restoredRules.protectedPaths)
                AiConversationStore(context).use{store->
                    val copied=store.loadMessages(store.listThreads(targetId).single().id)
                    assertEquals(listOf("Original request","Observed result"),copied.map{it.content})
                    assertTrue(copied.all{it.inherited});assertEquals(1,copied.last().activity.size)
                    assertTrue(store.loadWorkspaceTasks(targetId).single().completed)
                    assertEquals(3,store.loadMessages(store.listThreads(workspace).single().id).size)
                }
                assertTrue(runCatching{restoreTimeMachineAlternative(context,TimeMachineRestoreRequest(workspace,entry.id,"Duplicate"),targetId,target)}.isFailure)
                assertEquals("val original = 1",File(target,"Main.kt").readText())
            }
        }finally{
            listTimeMachine(records).forEach{records.save("time-machine-"+it.id,emptyMap())}
            records.save("time-machine-index",emptyMap())
            eraseCanvasPreview(File(context.noBackupFilesDir,"time-machine/"+contentId(workspace.toByteArray())))
            discardTimeMachineAlternative(context,targetId,target)
            discardTimeMachineAlternative(context,workspace,root)
            eraseCanvasPreview(parent)
        }
    }
}
