package com.astracode.connectors
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.ObjectId
import java.nio.file.Files
import kotlin.test.*
class GitConflictStageTest{
    @Test fun actualThreeStageConflictReadsThenStagesExactResolution(){
        val root=Files.createTempDirectory("git-conflict").toFile()
        try{
            val helper=WorkspaceGit(root);helper.initialize()
            val file=root.resolve("Main.kt")
            file.writeText("base\n");helper.stage("Main.kt")
            val base=helper.commit(helper.summary(),"Test","test@example.test","Base")
            Git.open(root).use{it.checkout().setCreateBranch(true).setName("fixture-incoming").setStartPoint(base).call()}
            file.writeText("theirs\n");helper.stage("Main.kt")
            val incoming=helper.commit(helper.summary(),"Test","test@example.test","Incoming")
            Git.open(root).use{it.checkout().setName("main").call()}
            file.writeText("ours\n");helper.stage("Main.kt")
            val head=helper.commit(helper.summary(),"Test","test@example.test","Ours")
            Git.open(root).use{g->
                g.repository.config.apply{setString("user",null,"name","Test");setString("user",null,"email","test@example.test");save()}
                g.merge().include(ObjectId.fromString(incoming)).call()
            }
            assertTrue("Main.kt" in helper.summary().conflicts)
            val conflict=helper.mergeConflictInputs("Main.kt")
            assertEquals("base\n",conflict.base);assertEquals("ours\n",conflict.ours);assertEquals("theirs\n",conflict.incoming)
            file.writeText("resolved\n")
            assertFails{helper.stageResolvedConflict("Main.kt",head,requireNotNull(conflict.conflictSignature),"stale")}
            helper.stageResolvedConflict("Main.kt",head,requireNotNull(conflict.conflictSignature),"resolved\n")
            assertFalse("Main.kt" in helper.summary().conflicts)
            assertTrue("Main.kt" in helper.summary().staged)
            assertEquals(head,helper.summary().head)
            assertEquals("resolved\n",file.readText())
        }finally{root.deleteRecursively()}
    }
}
