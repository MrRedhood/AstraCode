package com.astracode.connectors

import org.eclipse.jgit.api.Git
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class WorkspaceExplorerStatusTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun tracksIndexWorktreeMissingConflictsAndProtectedPaths() {
        val root = temp.newFolder("project")
        val local = WorkspaceGit(root)
        local.initialize()
        fun write(path: String, text: String) {
            File(root, path).apply { parentFile.mkdirs(); writeText(text) }
        }
        Git.open(root).use { git ->
            fun commit(message: String) = git.commit().setMessage(message)
                .setAuthor("Fixture", "fixture@example.invalid")
                .setCommitter("Fixture", "fixture@example.invalid").call()
            write("src/shared.txt", "base\n")
            write("src/deleted.txt", "base\n")
            git.add().addFilepattern("src").call()
            commit("baseline")
            git.checkout().setCreateBranch(true).setName("feature").call()
            write("src/shared.txt", "feature\n")
            git.add().addFilepattern("src/shared.txt").call()
            val feature = commit("feature")
            git.checkout().setName("main").call()
            write("src/shared.txt", "main\n")
            git.add().addFilepattern("src/shared.txt").call()
            commit("main")
            git.merge().include(feature.id).call()
            write("src/staged.txt", "staged\n")
            git.add().addFilepattern("src/staged.txt").call()
            write("src/staged.txt", "modified since staging\n")
            write("src/new.txt", "new\n")
            assertTrue(File(root, "src/deleted.txt").delete())
            write(".env", "not a production secret\n")
            write("keys/release.key", "fixture\n")
            Files.createSymbolicLink(File(root,"external-link").toPath(), temp.newFile("outside").toPath())
            val result = local.explorerStatus()
            assertTrue("src/shared.txt" in result.conflicts)
            assertTrue("src/staged.txt" in result.staged)
            assertTrue("src/staged.txt" in result.working)
            assertTrue("src/deleted.txt" in result.working)
            assertTrue("src/new.txt" in result.working)
            assertFalse(result.partial)
            val paths = result.staged + result.working + result.conflicts
            assertFalse(".env" in paths)
            assertFalse("keys/release.key" in paths)
            assertFalse("external-link" in paths)
        }
    }

    @Test fun boundedChangedPathResultIsExplicit() {
        val root = temp.newFolder("bounded")
        val local = WorkspaceGit(root)
        local.initialize()
        repeat(40) { File(root, "file-$it.txt").writeText("fixture") }
        val result = local.explorerStatus(32)
        assertTrue(result.partial)
        assertEquals(32, result.working.size)
    }
}
