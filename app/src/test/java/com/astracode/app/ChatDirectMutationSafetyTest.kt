package com.astracode.app

import com.astracode.connectors.MessageActivity
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.TextFileSnapshot
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ChatDirectMutationSafetyTest {
    @Test fun lateSameMetadataEditCannotBeOverwrittenByAuthorizedChatWriteAndFreshRetrySucceeds() = runBlocking {
        val root=Files.createTempDirectory("chat-write-race")
        val path="Main.kt"
        val file=root.resolve(path)
        try {
            FileManagementSystem(root).use { real ->
                real.writeText(path,"val x=1")
                var race=true
                val wrapped=object:WorkspaceStorage by real {
                    override fun readTextFresh(relativePath:String):TextFileSnapshot {
                        val observed=real.readTextFresh(relativePath)
                        if(race && relativePath==path){
                            // Reproduce an outside writer after the chat has obtained its
                            // actual fresh source receipt, with unchanged length/timestamp.
                            val time=Files.getLastModifiedTime(file)
                            Files.write(file,"val x=2".toByteArray())
                            Files.setLastModifiedTime(file,time)
                            race=false
                        }
                        return observed
                    }
                }
                val events=mutableListOf<MessageActivity>()
                val previews=mutableListOf<String>()
                val host=ChatAccess(null,root.toString(),{call->changeChatFile(wrapped,call)},{},
                    executeTracked={call,preview->changeChatFile(wrapped,call){value->previews+=value;preview(value)}})
                val session=ToolSession(setOf(ChatTool.WRITE),"Test",host,
                    approve={_,_,_->error("Full Access fixture should not prompt")},
                    record={events+=it},permissions=ChatPermissions(AccessLevel.FULL),progress={})
                val refused=requireNotNull(session.run(ToolCall(ChatTool.WRITE,path,"val x=3")))
                assertFalse(refused.ok)
                assertTrue(refused.text.contains("changed",ignoreCase=true))
                assertEquals("val x=2",file.toFile().readText(Charsets.UTF_8))
                assertFalse(events.single().succeeded)
                assertTrue(previews.isEmpty())

                val accepted=requireNotNull(session.run(ToolCall(ChatTool.WRITE,path,"val x=4")))
                assertTrue(accepted.ok)
                assertEquals("val x=4",file.toFile().readText(Charsets.UTF_8))
                assertTrue(events.last().succeeded)
                assertTrue(previews.single().contains("val x=2"))
                assertTrue(previews.single().contains("val x=4"))
            }
        } finally { root.toFile().deleteRecursively() }
    }
    @Test fun competingFileAfterInitialCreateCheckIsNeverOverwrittenOrReportedAsCreated()=runBlocking{
        val root=Files.createTempDirectory("chat-create-race")
        val target="New.kt"
        try{
            FileManagementSystem(root).use{real->
                var race=true
                val wrapped=object:WorkspaceStorage by real{
                    override fun exists(relativePath:String):Boolean{
                        val observed=real.exists(relativePath)
                        if(race&&relativePath==target&&!observed){
                            Files.write(root.resolve(target),"competing private bytes".toByteArray())
                            race=false
                        }
                        return observed
                    }
                }
                val events=mutableListOf<MessageActivity>()
                val previews=mutableListOf<String>()
                val host=ChatAccess(null,root.toString(),{call->changeChatFile(wrapped,call)},{},
                    executeTracked={call,preview->changeChatFile(wrapped,call){value->previews+=value;preview(value)}})
                val session=ToolSession(setOf(ChatTool.CREATE),"Test",host,
                    approve={_,_,_->error("Full Access fixture should not prompt")},
                    record={events+=it},permissions=ChatPermissions(AccessLevel.FULL),progress={})
                val refused=requireNotNull(session.run(ToolCall(ChatTool.CREATE,target,"must not overwrite")))
                assertFalse(refused.ok)
                assertEquals("competing private bytes",root.resolve(target).toFile().readText())
                assertFalse(events.single().succeeded)
                assertTrue(previews.isEmpty())
                val created=requireNotNull(session.run(ToolCall(ChatTool.CREATE,"Dockerfile","FROM example")))
                assertTrue(created.ok)
                assertEquals("Created Dockerfile",created.text)
                assertEquals("FROM example",root.resolve("Dockerfile").toFile().readText())
                assertTrue(events.last().succeeded)
                assertTrue(previews.single().contains("Dockerfile"))
                assertEquals("competing private bytes",root.resolve(target).toFile().readText())
            }
        }finally{root.toFile().deleteRecursively()}
    }
}
