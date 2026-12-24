package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationStore
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class UniversalSearchAndroidTest{
    @Test fun actualLocalSourceChatAndEncryptedDocumentationSearch(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"universal-search").toFile()
        val id=UUID.randomUUID().toString()
        val records=ProjectRecords(context,id)
        val store=AiConversationStore(context)
        val thread=store.createThread(id,"Independent Mercury project")
        val other=store.createThread(id+"-other","Mercury other workspace")
        try{
            root.resolve("Mercury.kt").writeText("val planet = \"Mercury\"\n")
            val doc=newLocalDocumentation("Mercury guide","Local import","Mercury is a fixture")
            storeLocalDocumentation(records,listOf(doc))
            FileManagementSystem(root.toPath()).use{storage->
                val result=runBlocking{localUniversalSearch(storage,id,store,records,"Mercury")}
                assertTrue(result.hits.any{it.link==AstraLink.File("Mercury.kt")})
                assertTrue(result.hits.any{it.link==AstraLink.Source("Mercury.kt",1)})
                assertTrue(result.hits.any{it.link==AstraLink.Chat(thread.id)})
                assertFalse(result.hits.any{it.link==AstraLink.Chat(other.id)})
                assertTrue(result.hits.any{it.link==AstraLink.Documentation(doc.id)})
            }
        }finally{
            store.deleteThread(thread.id);store.deleteThread(other.id);store.close()
            storeLocalDocumentation(records,emptyList());root.deleteRecursively()
        }
    }
}
