package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiConversationStore
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test

class PortableCapsuleAndroidTest{
    @Test fun roundTripIntoFreshAlternativeKeepsHistoricalStateAndOriginalUntouched()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val sourceId="capsule-source-"+UUID.randomUUID()
        val importId="capsule-import-"+UUID.randomUUID()
        val targetId="capsule-target-"+UUID.randomUUID()
        val parent=Files.createTempDirectory(context.cacheDir.toPath(),"capsule-fixture").toFile().canonicalFile
        val root=File(parent,"source").apply{mkdir()}
        val importer=File(parent,"importer").apply{mkdir()}
        val target=File(parent,"target")
        val prefs=context.getSharedPreferences("capsule-fixture",Context.MODE_PRIVATE)
        val sourceRecords=ProjectRecords(context,sourceId)
        val receiverRecords=ProjectRecords(context,importId)
        val password="portable-capsule-fixture".toCharArray()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("Main.kt","fun value() = 1")
                storage.writeText("report.txt","Test passed")
                storage.writeText(".env","LOCAL_PRIVATE=excluded")
                AiConversationStore(context).use{store->
                    val thread=store.createThread(sourceId,"Original")
                    store.appendMessage(thread.id,AiConversationRole.USER,"Develop a local app")
                    store.appendMessage(thread.id,AiConversationRole.ASSISTANT,"Tests passed")
                    val task=store.saveWorkspaceTask(sourceId,"Fixture task")
                    store.setWorkspaceTaskCompleted(sourceId,task.id,true)
                }
                val recipe=OfflineRecipe("Fixture",listOf(OfflineNode(OfflineAction.CHECK)))
                sourceRecords.save("offline-flow-library",mapOf(recipe.name to recipe.encode()))
                // TimeMachine capture uses explicit state and private encryption.
                // Reuse the real capsule encoder with the exact capture metadata;
                // request export through same helper by driving its review gate.
                val run=DevelopmentRun(context,sourceId,storage,prefs,ExtensionShelf(context,sourceId),Mutex())
                run.latest={ChatAccess(null,root.path,{error("Unexpected external tool")},{})}
                ChatPermissions(AccessLevel.FULL).save(prefs,sourceId)
                run.load()
                val wrapped=makeCapsuleFixture(context,sourceId,storage,sourceRecords,recipe,password)
                try{
                    val imported=openPortableCapsule(wrapped,password)
                    try{
                        val snapshot=registerPortableCapsule(context,importId,receiverRecords,imported)
                        storage.writeText("Main.kt","fun value() = 2")
                        restoreTimeMachineAlternative(context,TimeMachineRestoreRequest(importId,snapshot.id,"Portable"),targetId,target)
                        assertEquals("fun value() = 1",File(target,"Main.kt").readText())
                        assertFalse(File(target,".env").exists())
                        assertEquals("Test passed",File(target,"capsule-artifacts/report.txt").readText())
                        assertEquals("fun value() = 2",storage.readText("Main.kt").text)
                        assertTrue(storage.exists(".env"))
                        assertFalse(File(importer,"Main.kt").exists())
                        val targetRecords=ProjectRecords(context,targetId)
                        assertEquals(recipe.encode(),targetRecords.read("offline-flow-library")[recipe.name])
                        assertTrue(targetRecords.read("capsule-compatibility").containsKey("receiving-architecture"))
                        AiConversationStore(context).use{store->
                            val messages=store.loadMessages(store.listThreads(targetId).single().id)
                            assertEquals(listOf("Develop a local app","Tests passed"),messages.map{it.content})
                            assertTrue(messages.all{it.inherited})
                            assertTrue(store.loadWorkspaceTasks(targetId).single().completed)
                        }
                        assertTrue(runCatching{restoreTimeMachineAlternative(context,TimeMachineRestoreRequest(importId,snapshot.id,"Duplicate"),targetId,target)}.isFailure)
                        assertEquals("fun value() = 1",File(target,"Main.kt").readText())
                    }finally{imported.encryptedSource.fill(0)}
                }finally{wrapped.fill(0)}
            }
        }finally{
            password.fill('\u0000')
            for(id in listOf(sourceId,importId)){
                val records=ProjectRecords(context,id)
                listTimeMachine(records).forEach{records.save("time-machine-"+it.id,emptyMap())}
                records.save("time-machine-index",emptyMap());records.save("offline-flow-library",emptyMap())
                eraseCanvasPreview(File(context.noBackupFilesDir,"time-machine/"+contentId(id.toByteArray())))
            }
            discardTimeMachineAlternative(context,targetId,target)
            discardTimeMachineAlternative(context,sourceId,root)
            discardTimeMachineAlternative(context,importId,importer)
            eraseCanvasPreview(parent)
            prefs.edit().clear().apply()
        }
    }
    private suspend fun makeCapsuleFixture(context:Context,id:String,storage:FileManagementSystem,
        records:ProjectRecords,recipe:OfflineRecipe,password:CharArray):ByteArray{
        val entry=createTimeMachineSnapshot(context,id,storage,records,"Fixture",mapOf("running" to "false","goal" to "Local"))
        val metadata=records.read("time-machine-"+entry.id)+mapOf(
            "capsule-assets" to encodeCapsuleExtras(mapOf("report.txt" to "Test passed".toByteArray())),
            "capsule-config" to org.json.JSONObject().put("offline-workflows",org.json.JSONObject(mapOf(recipe.name to recipe.encode())))
                .put("source-architecture","fixture ABI").put("source-sdk","36").toString())
        val source=File(context.noBackupFilesDir,"time-machine/"+contentId(id.toByteArray())+"/"+entry.id+".bundle").readBytes()
        return try{sealPortableCapsule(PortableCapsule(metadata,source),password)}finally{source.fill(0)}
    }
}
