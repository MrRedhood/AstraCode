package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.TextFileSnapshot
import com.astracode.filesystem.TextFileWriteResult
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.app.storage.WorkspaceSafety
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class GuardedSourceReadUiTest {
    @Test fun staleMetadataCannotBypassTransactionOrCredentialGuards() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"uncached-guards")
        try {
            FileManagementSystem(root).use { storage ->
                val records = ProjectRecords(context,UUID.randomUUID().toString())
                fun externalEdit(path: String,before: String,after: String) {
                    require(before.toByteArray().size == after.toByteArray().size)
                    storage.writeText(path,before)
                    assertEquals(before,storage.readText(path).text)
                    val target = root.resolve(path)
                    val timestamp = Files.getLastModifiedTime(target)
                    Files.write(target,after.toByteArray())
                    Files.setLastModifiedTime(target,timestamp)
                }
                externalEdit("Important.kt","val value = 1","val value = 2")
                assertTrue(runCatching { applyRevisions(storage,records,listOf(
                    Revision("Important.kt","val value = 1","val value = 3"))) }.isFailure)
                assertEquals("val value = 2",root.resolve("Important.kt").toFile().readText())
                assertTrue(records.read("pending").isEmpty())
                val before = "val key = \"" + "A".repeat(28) + "\""
                val secret = "val key = \"sk-" + "B".repeat(25) + "\""
                externalEdit("Main.kt",before,secret)
                assertTrue(runCatching { changeChatFile(storage,ToolCall(ChatTool.WRITE,"Main.kt","safe replacement")) }.isFailure)
                assertEquals(secret,root.resolve("Main.kt").toFile().readText())
            }
        } finally { root.toFile().deleteRecursively() }
    }
    @Test fun reviewedTransactionDoesNotOverwriteLateSameMetadataExternalEdit(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"review-write-race")
        val records=ProjectRecords(context,"review-race-"+UUID.randomUUID())
        try{
            FileManagementSystem(root).use{real->
                real.writeText("Main.kt","val value = 1")
                var reads=0
                val wrapped=object:WorkspaceStorage by real{
                    override fun readTextFresh(relativePath:String):TextFileSnapshot{
                        val snapshot=real.readTextFresh(relativePath)
                        // First read is the transaction's initial validation.
                        // Second is the actual save's fresh reviewed receipt.
                        if(relativePath=="Main.kt"&&++reads==2){
                            val target=root.resolve(relativePath)
                            val timestamp=Files.getLastModifiedTime(target)
                            Files.write(target,"val value = 2".toByteArray())
                            Files.setLastModifiedTime(target,timestamp)
                        }
                        return snapshot
                    }
                }
                val failure=runCatching{applyRevisions(wrapped,records,listOf(
                    Revision("Main.kt","val value = 1","val value = 3")))}.exceptionOrNull()
                assertTrue(failure is com.astracode.filesystem.WorkspaceTextConflictException)
                assertEquals("val value = 2",root.resolve("Main.kt").toFile().readText())
                assertEquals(setOf("Main.kt"),records.read("pending").keys)
                assertTrue(runCatching{pendingRecoveryPlan(real,records)}.isFailure)
            }
        }finally{records.save("pending",emptyMap());root.toFile().deleteRecursively()}
    }

    @Test fun rollbackRestoresVerifiedEditButNeverUnattemptedExternalProposedText(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"review-rollback")
        val records=ProjectRecords(context,"review-rollback-"+UUID.randomUUID())
        try{
            FileManagementSystem(root).use{real->
                real.writeText("a.kt","original A")
                real.writeText("b.kt","original B")
                real.writeText("c.kt","original C")
                val wrapped=object:WorkspaceStorage by real{
                    private fun beforeWrite(path:String){
                        if(path=="b.kt"){
                            // The failed attempted B and untouched C are
                            // independent external file writes. C happens
                            // to match the transaction's proposed after-text.
                            Files.write(root.resolve("b.kt"),"external B".toByteArray())
                            Files.write(root.resolve("c.kt"),"planned C".toByteArray())
                            throw IOException("Injected failure before B mutation")
                        }
                    }
                    override fun writeText(relativePath:String,text:String):TextFileWriteResult{
                        beforeWrite(relativePath);return real.writeText(relativePath,text)
                    }
                    override fun writeTextIfUnchanged(relativePath:String,text:String,expectedSourceSha256:String):TextFileWriteResult{
                        beforeWrite(relativePath);return real.writeTextIfUnchanged(relativePath,text,expectedSourceSha256)
                    }
                }
                assertTrue(runCatching{applyRevisions(wrapped,records,listOf(
                    Revision("a.kt","original A","planned A"),
                    Revision("b.kt","original B","planned B"),
                    Revision("c.kt","original C","planned C")
                ))}.isFailure)
                assertEquals("original A",real.readTextFresh("a.kt").text)
                assertEquals("external B",real.readTextFresh("b.kt").text)
                assertEquals("planned C",real.readTextFresh("c.kt").text)
                assertEquals(setOf("b.kt"),records.read("pending").keys)
                assertTrue(runCatching{pendingRecoveryPlan(real,records)}.isFailure)
                // Explicitly reviewed recovery of the one attempted path still
                // works, without mistakenly adding the unattempted C.
                real.writeText("b.kt","planned B")
                val reviewed=pendingRecoveryPlan(real,records)
                assertEquals(listOf(Revision("b.kt","planned B","original B")),reviewed)
                recoverTransaction(real,records,reviewed)
                assertEquals("original B",real.readTextFresh("b.kt").text)
                assertEquals("planned C",real.readTextFresh("c.kt").text)
                assertTrue(records.read("pending").isEmpty())
            }
        }finally{records.save("pending",emptyMap());root.toFile().deleteRecursively()}
    }

    @Test fun uncertainAttemptIsKeptForExplicitRecoveryInsteadOfAutomaticRollback(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"review-uncertain")
        val records=ProjectRecords(context,"review-uncertain-"+UUID.randomUUID())
        try{
            FileManagementSystem(root).use{real->
                real.writeText("a.kt","old A")
                real.writeText("b.kt","old B")
                val wrapped=object:WorkspaceStorage by real{
                    private fun afterWrite(path:String,text:String,result:TextFileWriteResult):TextFileWriteResult{
                        if(path=="b.kt"&&text=="new B")throw IOException("Publication outcome was not returned")
                        return result
                    }
                    override fun writeText(relativePath:String,text:String):TextFileWriteResult=
                        afterWrite(relativePath,text,real.writeText(relativePath,text))
                    override fun writeTextIfUnchanged(relativePath:String,text:String,expectedSourceSha256:String):TextFileWriteResult=
                        afterWrite(relativePath,text,real.writeTextIfUnchanged(relativePath,text,expectedSourceSha256))
                }
                assertTrue(runCatching{applyRevisions(wrapped,records,listOf(
                    Revision("a.kt","old A","new A"),Revision("b.kt","old B","new B")
                ))}.isFailure)
                assertEquals("old A",real.readTextFresh("a.kt").text)
                assertEquals("new B",real.readTextFresh("b.kt").text)
                assertEquals(setOf("b.kt"),records.read("pending").keys)
                val reviewed=pendingRecoveryPlan(real,records)
                assertEquals(listOf(Revision("b.kt","new B","old B")),reviewed)
                recoverTransaction(real,records,reviewed)
                assertEquals("old B",real.readTextFresh("b.kt").text)
                assertTrue(records.read("pending").isEmpty())
            }
        }finally{records.save("pending",emptyMap());root.toFile().deleteRecursively()}
    }

    @Test fun reviewedTrashMoveRechecksBytesAfterWritingItsReceipt(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"review-trash-race")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("Main.kt","reviewed")
                var race=true
                val wrapped=object:WorkspaceStorage by real{
                    override fun writeText(relativePath:String,text:String):TextFileWriteResult{
                        val result=real.writeText(relativePath,text)
                        if(race&&relativePath.startsWith(WorkspaceSafety.TRASH_DIRECTORY+"/items/")&&relativePath.endsWith("/item.properties")){
                            race=false
                            Files.write(root.resolve("Main.kt"),"external update".toByteArray())
                        }
                        return result
                    }
                }
                assertTrue(runCatching{saveSource(wrapped,Revision("Main.kt","reviewed",null))}.isFailure)
                assertEquals("external update",real.readTextFresh("Main.kt").text)
                assertTrue(WorkspaceSafety.listTrash(real).isEmpty())
            }
        }finally{root.toFile().deleteRecursively()}
    }
}
