package com.astracode.connectors

import org.eclipse.jgit.api.Git
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WorkspaceGitGraphTest {
    @Test fun reportsMergeTopologyAndChangesAgainstEitherParentWithoutModifyingRefs() {
        val root = Files.createTempDirectory("local-graph-test").toFile()
        try {
            Git.init().setDirectory(root).setInitialBranch("main").call().use { git ->
                git.repository.config.apply {
                    setString("user",null,"name","Fixture")
                    setString("user",null,"email","fixture@example.invalid")
                    save()
                }
                fun save(name: String, message: String): String {
                    File(root,name).writeText("fixture:" + name)
                    git.add().addFilepattern(name).call()
                    return git.commit().setMessage(message).call().name
                }
                val base = save("Base.kt","Initial")
                git.branchCreate().setName("topic-fixture").call()
                git.checkout().setName("topic-fixture").call()
                val topic = save("Feature.kt","Topic work")
                git.checkout().setName("main").call()
                val main = save("Main.kt","Main work")
                val merged = git.merge().include(git.repository.findRef("topic-fixture")).call().newHead.name
                val graph = WorkspaceGit(root)
                val commits = graph.historyGraph()
                val latest = commits.first()
                assertTrue(latest.head)
                assertEquals(merged,latest.id)
                assertEquals(listOf(main,topic),latest.parents)
                assertEquals(listOf("main"),latest.localBranches)
                assertEquals(listOf("topic-fixture"),commits.single { it.id == topic }.localBranches)
                assertEquals(listOf(GitGraphChange("ADD","Feature.kt")),graph.historyChanges(merged))
                assertEquals(listOf(GitGraphChange("ADD","Main.kt")),graph.historyChanges(merged,1))
                assertEquals(listOf(GitGraphChange("ADD","Base.kt")),graph.historyChanges(base))
                assertEquals(merged,git.repository.resolve("HEAD").name)
            }
        } finally { root.deleteRecursively() }
    }
}
