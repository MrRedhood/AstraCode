package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.attribute.FileTime

class ChatProjectExcerptsTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun onlySelectedLinesAndExactNewlinesAreInserted(){
        val source=ProjectExcerptSource("src/Main.kt","top\r\nval café = 2\r\nbottom\r\n","hash")
        assertEquals(3,source.lines)
        val item=previewProjectExcerpt(source,2,2)
        assertEquals("val café = 2\r\n",item.passage)
        assertEquals(item.passage.toByteArray(Charsets.UTF_8).size,item.bytes)
        assertTrue(item.insertion.contains("src/Main.kt, lines 2–2"))
        assertFalse(item.insertion.contains("bottom"))
        assertFalse(item.insertion.contains("top"))
        assertTrue(appendChatRecipe("Keep my draft",item.insertion)!!.startsWith("Keep my draft\n\nQuoted project source"))
    }

    @Test fun rangeAndByteBoundsNeverClipSource(){
        val many=ProjectExcerptSource("src/Main.kt","sample\n".repeat(201),"hash")
        assertTrue(runCatching{previewProjectExcerpt(many,1,201)}.isFailure)
        assertTrue(runCatching{previewProjectExcerpt(many,0,1)}.isFailure)
        assertTrue(runCatching{previewProjectExcerpt(many,3,2)}.isFailure)
        val oversized=ProjectExcerptSource("Main.kt","界".repeat(3000),"hash")
        assertTrue(runCatching{previewProjectExcerpt(oversized,1,1)}.isFailure)
        val fences=previewProjectExcerpt(ProjectExcerptSource("readme.md","```\nHello\n```","hash"),1,3)
        assertTrue(fences.insertion.contains("\n````\n```\nHello\n```\n````"))
    }

    @Test fun realFilesAreScopedAndSameSizeSameTimestampEditInvalidatesPreview(){
        val root=temp.newFolder("project").toPath()
        Files.createDirectories(root.resolve("src"))
        val current=root.resolve("src/Main.kt")
        Files.write(current,"val a = 1\n".toByteArray())
        val outside=temp.newFile("Outside.kt").toPath()
        Files.write(outside,"outside".toByteArray())
        Files.createSymbolicLink(root.resolve("Link.kt"),outside)
        Files.write(root.resolve("local.properties"),"sdk.dir=/private".toByteArray())
        Files.write(root.resolve("secret.kt"),"hidden".toByteArray())
        Files.write(root.resolve("Broken.kt"),byteArrayOf(0xc3.toByte(),0x28))
        Files.write(root.resolve("Config.kt"),"const val token = \"ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789\"".toByteArray())
        FileManagementSystem(root).use{storage->
            val listing=browseProjectExcerpts(storage,"").entries.map{it.path}
            assertTrue("src" in listing)
            assertFalse("Link.kt" in listing)
            assertFalse("local.properties" in listing)
            assertFalse("secret.kt" in listing)
            assertTrue(runCatching{readProjectExcerpt(storage,"../Outside.kt")}.isFailure)
            assertTrue(runCatching{readProjectExcerpt(storage,"Link.kt")}.isFailure)
            assertTrue(runCatching{readProjectExcerpt(storage,"Broken.kt")}.isFailure)
            assertTrue(runCatching{readProjectExcerpt(storage,"Config.kt")}.isFailure)
            val reviewed=previewProjectExcerpt(readProjectExcerpt(storage,"src/Main.kt"),1,1)
            assertTrue(checkProjectExcerpt(storage,reviewed))
            val stamp=Files.getLastModifiedTime(current)
            Files.write(current,"val a = 2\n".toByteArray())
            Files.setLastModifiedTime(current,stamp)
            assertFalse(checkProjectExcerpt(storage,reviewed))
            assertEquals("val a = 2\n",readProjectExcerpt(storage,"src/Main.kt").text)
        }
    }
}
