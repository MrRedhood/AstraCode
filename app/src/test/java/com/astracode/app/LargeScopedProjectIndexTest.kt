package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class LargeScopedProjectIndexTest{
    private fun writeString(path:java.nio.file.Path,text:String)=Files.write(path,text.toByteArray(Charsets.UTF_8))
    @Test fun streamsBeyondPreviousThousandFileLimitAndReusesUnchangedDeclarations()=runBlocking{
        val root=Files.createTempDirectory("large-symbol-index")
        try{
            for(i in 0 until 1025)writeString(root.resolve("A"+i.toString().padStart(4,'0')+".kt"),"package demo\nclass Class"+i+"\n")
            writeString(root.resolve("Tail.kt"),"package demo\nclass Tail\n")
            writeString(root.resolve("Use.kt"),"package demo\nfun use(value:Tail) = value\n")
            FileManagementSystem(root).use{storage->
                val index=buildLargeScopedIndex(storage)
                assertEquals(1027,index.files.size)
                assertTrue(index.completeInventory)
                assertEquals(1,index.search("demo.Tail").total)
                val declaration=index.search("demo.Tail").displayed.single()
                assertTrue(index.references(storage,declaration).hits.any{it.path=="Use.kt"})
                writeString(root.resolve("Use.kt"),"package demo\nfun changed() = 1\n")
                val stale=index.references(storage,declaration)
                assertEquals(1,stale.staleFiles)
                val refreshed=buildLargeScopedIndex(storage,index)
                assertEquals(1026,refreshed.reused);assertEquals(1,refreshed.refreshed)
                assertTrue(refreshed.references(storage,refreshed.search("demo.Tail").displayed.single()).hits.none{it.path=="Use.kt"})
                writeString(root.resolve("Tail.kt"),"package demo\nclass Other\n")
                assertTrue(runCatching{index.references(storage,declaration)}.isFailure)
            }
        }finally{root.toFile().deleteRecursively()}
    }
    @Test fun indexesLargeLogicalInputWithoutWholeProjectSourceMap()=runBlocking{
        val root=Files.createTempDirectory("large-symbol-bytes")
        try{
            val comment="// "+("filler ".repeat(25))+"\n"
            val filler=comment.repeat(1500)
            for(i in 0 until 20)writeString(root.resolve("Large"+i+".kt"),"package large\nclass Large"+i+"\n"+filler)
            FileManagementSystem(root).use{storage->
                val index=buildLargeScopedIndex(storage)
                assertTrue(index.inputBytes>4*1024*1024)
                assertEquals(20,index.files.size)
                assertTrue(index.completeInventory)
                assertTrue(index.search("large.Large19").displayed.any{it.path=="Large19.kt"})
            }
        }finally{root.toFile().deleteRecursively()}
    }
}
