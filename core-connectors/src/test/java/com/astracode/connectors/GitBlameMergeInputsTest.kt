package com.astracode.connectors
import java.nio.file.Files
import kotlin.test.*
class GitBlameMergeInputsTest{
    @Test fun actualCommittedLineAndCommonAncestorReadPreserveHead(){
        val root=Files.createTempDirectory("git-blame-merge").toFile()
        try{
            val git=WorkspaceGit(root);git.initialize()
            val file=root.resolve("Main.kt")
            file.writeText("first\nsecond\n");git.stage("Main.kt")
            val base=git.commit(git.summary(),"First","first@example.test","Base")
            file.writeText("first\nchanged\n");git.stage("Main.kt")
            val head=git.commit(git.summary(),"Second","second@example.test","Edit second")
            val line=git.blameLine("Main.kt",1,file.readText())
            assertEquals(base,line.commit);assertEquals("First",line.author)
            assertEquals(head,git.blameLine("Main.kt",2,file.readText()).commit)
            val versions=git.mergeInputs("Main.kt",base,head)
            assertEquals("first\nsecond\n",versions.base);assertEquals("first\nchanged\n",versions.incoming)
            assertEquals(head,git.summary().head)
            assertFails{git.blameLine("Main.kt",1,"stale")}
            assertFails{git.mergeInputs("Main.kt",head,base)}
        }finally{root.deleteRecursively()}
    }
}
