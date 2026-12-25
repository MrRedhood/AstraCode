package com.astracode.connectors

import java.nio.file.Files
import kotlin.test.*

class WorkspaceGitTest {
    @Test fun publicCloneChecksOutOnlyIntoANewDirectory() {
        assertNull(ProjectClone.githubUrl("https://example.org/other/repo"))
        assertNull(ProjectClone.githubUrl("owner/.."))
        assertEquals("https://github.com/example/app.git",ProjectClone.githubUrl("example/app"))
        val parent = Files.createTempDirectory("astra-clone").toFile()
        try {
            val source = parent.resolve("source").apply { mkdir() }
            val target = parent.resolve("new").apply { mkdir() }
            val git = WorkspaceGit(source)
            git.initialize()
            source.resolve("screen.kt").writeText("class Screen")
            git.stage("screen.kt")
            git.commit(git.summary(),"Astra","test@example.com","Screen")
            ProjectClone.cloneNew(source.toURI().toString(),target)
            assertEquals("class Screen",target.resolve("screen.kt").readText())
            assertEquals(git.summary().head,WorkspaceGit(target).summary().head)
            assertEquals(git.summary().branch, WorkspaceGit(target).summary().branch)
            assertTrue(WorkspaceGit(target).summary().staged.isEmpty())
            assertTrue(WorkspaceGit(target).summary().changed.isEmpty())
            assertFails { ProjectClone.cloneNew(source.toURI().toString(),target) }
        } finally { parent.deleteRecursively() }
    }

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

    @Test fun trackingRefreshUsesExactIsolatedRepositoryAndNeverMovesWorkingBranch() {
        val parent = Files.createTempDirectory("astra-tracking").toFile()
        try {
            fun make(name:String, text:String):Pair<java.io.File,String> {
                val root=parent.resolve(name).apply { mkdir() }
                val git=WorkspaceGit(root);git.initialize()
                root.resolve("Main.kt").writeText(text)
                git.stage("Main.kt")
                val head=git.commit(git.summary(),"Test","test@example.org",name)
                org.eclipse.jgit.api.Git.open(root).use { jgit ->
                    jgit.repository.config.setString("remote","origin","url","https://github.com/example/app.git")
                    jgit.repository.config.save()
                    val ref=jgit.repository.updateRef("refs/remotes/origin/main")
                    ref.setNewObjectId(org.eclipse.jgit.lib.ObjectId.fromString(head));ref.forceUpdate()
                }
                return root to head
            }
            val (project,localHead)=make("project","local")
            val (isolated,remoteHead)=make("isolated","remote")
            val (other,otherHead)=make("other","other")
            // Even if project-controlled Git config attempts to rewrite the
            // isolated file transport, the verified tracking ref cannot use it.
            org.eclipse.jgit.api.Git.open(project).use { git ->
                git.repository.config.setString("url",other.toURI().toString(),"insteadOf",isolated.toURI().toString())
                git.repository.config.save()
            }
            val rewritten=runCatching { ProjectClone.updateTracking(project,isolated) }
            org.eclipse.jgit.api.Git.open(project).use { git ->
                val observed=git.repository.resolve("refs/remotes/origin/main")?.name
                assertNotEquals(otherHead,observed)
                if(rewritten.isSuccess)assertEquals(remoteHead,observed) else assertEquals(localHead,observed)
                git.repository.config.unsetSection("url",other.toURI().toString())
                git.repository.config.save()
            }
            // A cancellation before the tracking step cannot mutate the local branch.
            val beforeCancel=org.eclipse.jgit.api.Git.open(project).use { git ->
                git.repository.resolve("refs/remotes/origin/main")?.name
            }
            assertFailsWith<InterruptedException>{ProjectClone.updateTracking(project,isolated,cancelled={true})}
            org.eclipse.jgit.api.Git.open(project).use { git ->
                assertEquals(beforeCancel,git.repository.resolve("refs/remotes/origin/main")?.name)
            }
            // The actual local tracking update must work once the rewrite is gone.
            ProjectClone.updateTracking(project,isolated)
            org.eclipse.jgit.api.Git.open(project).use { git ->
                assertEquals(remoteHead,git.repository.resolve("refs/remotes/origin/main")?.name)
                assertEquals(localHead,git.repository.resolve("HEAD")?.name)
            }
            assertEquals("local",project.resolve("Main.kt").readText())
            assertTrue(WorkspaceGit(project).summary().changed.isEmpty())
        } finally { parent.deleteRecursively() }
    }

}
