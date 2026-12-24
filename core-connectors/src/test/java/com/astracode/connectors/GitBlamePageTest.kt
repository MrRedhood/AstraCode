package com.astracode.connectors
import java.nio.file.Files
import kotlin.test.*
class GitBlamePageTest{
    @Test fun exactSavedAndCommittedPageRejectsDirtyOrChangedHead(){
        val root=Files.createTempDirectory("git-blame-page").toFile()
        try{
            val g=WorkspaceGit(root);g.initialize()
            val file=root.resolve("Main.kt")
            file.writeText("first\nsecond\n");g.stage("Main.kt")
            val first=g.commit(g.summary(),"First","first@example.test","Initial")
            val saved="first\nchanged\n";file.writeText(saved);g.stage("Main.kt")
            val head=g.commit(g.summary(),"Second","second@example.test","Change second")
            val page=g.blamePage("Main.kt",1,12,saved)
            assertEquals(head,page.head);assertEquals(listOf(first,head),page.lines.map{it.commit})
            assertTrue(g.blamePageStillCurrent("Main.kt",head,saved))
            assertFails{g.blamePage("Main.kt",1,25,saved)}
            file.writeText("first\nexternal\n")
            assertFalse(g.blamePageStillCurrent("Main.kt",head,saved))
            assertFails{g.blamePage("Main.kt",1,12,saved)}
            file.writeText(saved)
            root.resolve("Other.kt").writeText("other");g.stage("Other.kt")
            g.commit(g.summary(),"Third","third@example.test","Other")
            assertFalse(g.blamePageStillCurrent("Main.kt",head,saved))
        }finally{root.deleteRecursively()}
    }
}
