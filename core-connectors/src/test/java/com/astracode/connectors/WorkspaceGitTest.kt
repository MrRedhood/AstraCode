package com.astracode.connectors

import java.nio.file.Files
import kotlin.test.*

class WorkspaceGitTest {
    @Test fun stagingCommittingDiffingAndUnstagingPreserveWorkingCopy() {
        val root = Files.createTempDirectory("workspace-git").toFile()
        try {
            val git = WorkspaceGit(root)
            assertFalse(git.initialized())
            git.initialize()
            val source = root.resolve("Main.kt")
            source.writeText("first\n")
            root.resolve(".astracode-trash").mkdirs()
            root.resolve(".astracode-trash/old.txt").writeText("deleted")
            assertEquals(listOf("Main.kt"), git.summary().changed)
            assertFails { git.stage("../escaped") }
            git.stage("Main.kt")
            val before = git.summary()
            assertEquals("first\n", git.diff("Main.kt", true))
            git.unstage("Main.kt")
            assertTrue(source.exists())
            source.writeText("second\n")
            git.stage("Main.kt")
            assertFails { git.commit(before, "Test", "test@example.org", "stale") }
            git.commit(git.summary(), "Test", "test@example.org", "initial")
            assertEquals(1, git.summary().history.size)
            source.writeText("third\n")
            assertContains(git.diff("Main.kt", false), "+third")
            git.stage("Main.kt")
            assertContains(git.diff("Main.kt", true), "-second")
            git.unstage("Main.kt")
            assertEquals("third\n", source.readText())
            assertTrue(git.summary().staged.isEmpty())
        } finally { root.deleteRecursively() }
    }
}
