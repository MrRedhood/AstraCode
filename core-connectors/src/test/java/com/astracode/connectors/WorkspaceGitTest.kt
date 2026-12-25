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

    @Test fun newFilePreviewDistinguishesSourceFromRealPatchAndNeverHidesTruncation() {
        val root=Files.createTempDirectory("astra-git-preview").toFile()
        try {
            val git=WorkspaceGit(root);git.initialize()
            val source=root.resolve("Main.txt")
            val literal="diff --git a/a b/a\n@@ -1 +1 @@\n-old\n+new"
            source.writeText(literal)
            val working=git.diffPreview("Main.txt",false)
            assertEquals(GitDiffKind.WORKING_FILE,working.kind)
            assertEquals(literal,working.text)
            assertFalse(working.hasHunks)
            assertFalse(working.truncated)
            git.stage("Main.txt")
            val indexed=git.diffPreview("Main.txt",true)
            assertEquals(GitDiffKind.INDEX_FILE,indexed.kind)
            assertEquals(literal,indexed.text)
            assertFalse(indexed.hasHunks)
            git.commit(git.summary(),"Test","test@example.org","Initial source")
            source.writeText("actual changed content\n")
            val actual=git.diffPreview("Main.txt",false)
            assertEquals(GitDiffKind.PATCH,actual.kind)
            assertTrue(actual.hasHunks)
            assertContains(actual.text,"+actual changed content")
            assertFalse(actual.truncated)
        } finally { root.deleteRecursively() }
    }

    @Test fun rawPreviewReportsBinaryOverLimitAndWholeUnicodePrefixForWorkingAndStaged() {
        val root=Files.createTempDirectory("astra-git-preview-bounds").toFile()
        try {
            val git=WorkspaceGit(root);git.initialize()
            val unicode=root.resolve("unicode.txt")
            val prefix="a".repeat(63999)
            unicode.writeText(prefix+"😀"+"tail")
            val exact=root.resolve("exact.txt").apply{writeText("b".repeat(64000))}
            val binary=root.resolve("binary.dat").apply{writeBytes(byteArrayOf(0,-1,10))}
            val invalid=root.resolve("invalid.txt").apply{writeBytes(byteArrayOf(-61,40))}
            val sourceLimit=root.resolve("limit.txt").apply{writeText("x".repeat(256*1024))}
            val oversized=root.resolve("large.txt").apply{writeText("x".repeat(256*1024+1))}
            for(staged in listOf(false,true)) {
                if(staged) listOf(unicode,exact,binary,invalid,sourceLimit,oversized).forEach{git.stage(it.name)}
                val preview=git.diffPreview(unicode.name,staged)
                assertTrue(preview.truncated)
                assertEquals(prefix,preview.text)
                assertEquals(prefix+"\n[Truncated]",git.diff(unicode.name,staged))
                assertFalse(git.diffPreview(exact.name,staged).truncated)
                assertEquals(64000,git.diffPreview(exact.name,staged).text.length)
                for(file in listOf(binary,invalid)){
                    val unavailable=git.diffPreview(file.name,staged)
                    assertEquals(GitDiffKind.UNAVAILABLE,unavailable.kind)
                    assertContains(unavailable.text,"text preview unavailable")
                    assertFalse(unavailable.hasHunks)
                    assertFalse(unavailable.text.contains('\uFFFD'))
                }
                val boundary=git.diffPreview(sourceLimit.name,staged)
                assertEquals(if(staged) GitDiffKind.INDEX_FILE else GitDiffKind.WORKING_FILE,boundary.kind)
                assertTrue(boundary.truncated)
                assertEquals("x".repeat(64000),boundary.text)
                val tooLarge=assertFailsWith<IllegalArgumentException> { git.diffPreview(oversized.name,staged) }
                assertContains(tooLarge.message ?: "", if(staged) "256 KiB preview limit" else "too large")
            }
            assertEquals(prefix+"😀"+"tail",unicode.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun trackedUnicodePatchCapNeverDisplaysBrokenCharacterOrClaimsComplete() {
        val root=Files.createTempDirectory("astra-git-patch-bounds").toFile()
        try {
            val git=WorkspaceGit(root);git.initialize()
            val source=root.resolve("Main.txt")
            source.writeText("initial\n");git.stage("Main.txt")
            git.commit(git.summary(),"Test","test@example.org","Initial source")
            source.writeText(("😀".repeat(100)+"\n").repeat(200))
            val patch=git.diffPreview("Main.txt",false)
            assertEquals(GitDiffKind.PATCH,patch.kind)
            assertTrue(patch.truncated)
            assertTrue(patch.hasHunks)
            assertFalse(patch.text.contains('\uFFFD'))
            assertEquals(patch.text,patch.text.toByteArray().decodeToString(throwOnInvalidSequence=true))
            assertTrue(patch.displayText.endsWith("[Truncated]"))
        } finally { root.deleteRecursively() }
    }

    @Test fun trackedBinaryChangeIsNotTextReviewButDeletionAndModeOnlyNeedNoAddedWhitespaceCheck() {
        val root=Files.createTempDirectory("astra-git-binary-patch").toFile()
        try {
            val git=WorkspaceGit(root);git.initialize()
            val source=root.resolve("asset.dat")
            source.writeBytes(byteArrayOf(0,1,2));git.stage(source.name)
            git.commit(git.summary(),"Test","test@example.org","Initial binary")
            source.writeBytes(byteArrayOf(0,3,4))
            val working=git.diffPreview(source.name,false)
            assertEquals(GitDiffKind.UNAVAILABLE,working.kind)
            assertTrue(working.checksNewContent)
            assertFalse(working.hasHunks)
            git.stage(source.name)
            val staged=git.diffPreview(source.name,true)
            assertEquals(GitDiffKind.UNAVAILABLE,staged.kind)
            assertTrue(staged.checksNewContent)
            assertContains(staged.text,"Binary content changed")
            git.unstage(source.name)
            assertTrue(source.delete())
            git.stage(source.name)
            val deletion=git.diffPreview(source.name,true)
            assertFalse(deletion.checksNewContent)
            git.unstage(source.name)
            source.writeBytes(byteArrayOf(0,1,2))
            // Change just the staged executable mode of the exact same blob;
            // this avoids depending on the host's filesystem executable bit.
            org.eclipse.jgit.api.Git.open(root).use { native ->
                val index=native.repository.lockDirCache()
                try {
                    val original=requireNotNull(index.getEntry(source.name))
                    val changed=org.eclipse.jgit.dircache.DirCacheEntry(source.name).apply {
                        setFileMode(org.eclipse.jgit.lib.FileMode.EXECUTABLE_FILE)
                        setObjectId(original.objectId)
                    }
                    val builder=index.builder()
                    builder.add(changed)
                    assertTrue(builder.commit())
                } finally { index.unlock() }
            }
            val mode=git.diffPreview(source.name,true)
            assertEquals(GitDiffKind.PATCH,mode.kind)
            assertFalse(mode.checksNewContent)
            assertFalse(mode.hasHunks)
            assertTrue(source.readBytes().contentEquals(byteArrayOf(0,1,2)))
        } finally { root.deleteRecursively() }
    }

    @Test fun committedAndConflictSourceCheckBlobByteLimitBeforeTextDecoding() {
        val root = Files.createTempDirectory("astra-git-source-bounds").toFile()
        try {
            val git = WorkspaceGit(root); git.initialize()
            val source = root.resolve("Main.txt")
            val smallText = "small committed source\n"
            source.writeText(smallText); git.stage(source.name)
            val small = git.commit(git.summary(), "Test", "test@example.org", "Small source")
            source.writeText("x".repeat(512*1024+1)); git.stage(source.name)
            val large = git.commit(git.summary(), "Test", "test@example.org", "Oversized source")

            // Two real commits; the small parent remains valid for comparison,
            // but reading the incoming large blob must hit the actual byte
            // limit rather than a later decoded-character check.
            val smallMerge = git.mergeInputs(source.name, small, small)
            assertEquals(smallText, smallMerge.base)
            assertEquals(smallText, smallMerge.incoming)
            val merge = assertFailsWith<IllegalArgumentException> { git.mergeInputs(source.name, small, large) }
            assertContains(merge.message ?: "", "512 KiB source limit")

            // The saved working source is deliberately smaller than HEAD.
            // Blame must reject HEAD's oversized blob before comparing bytes.
            source.writeText(smallText)
            val blame = assertFailsWith<IllegalArgumentException> { git.blamePage(source.name, 1, 1, smallText) }
            assertContains(blame.message ?: "", "512 KiB source limit")

            // Supply real stage 1/2/3 entries with the actual repository blob
            // IDs. This exercises mergeConflictInputs, not a mocked loader.
            org.eclipse.jgit.api.Git.open(root).use { native ->
                val repo = native.repository
                val smallBlob = requireNotNull(repo.resolve("$small:${source.name}"))
                val largeBlob = requireNotNull(repo.resolve("$large:${source.name}"))
                fun conflict(incoming: org.eclipse.jgit.lib.ObjectId) {
                    val index = repo.lockDirCache()
                    try {
                        val builder = index.builder()
                        listOf(smallBlob, smallBlob, incoming).forEachIndexed { i, id ->
                            builder.add(org.eclipse.jgit.dircache.DirCacheEntry(source.name, i+1).apply {
                                setFileMode(org.eclipse.jgit.lib.FileMode.REGULAR_FILE)
                                setObjectId(id)
                            })
                        }
                        assertTrue(builder.commit())
                    } finally { index.unlock() }
                }
                conflict(smallBlob)
                val smallConflict = git.mergeConflictInputs(source.name)
                assertEquals(smallText, smallConflict.base)
                assertEquals(smallText, smallConflict.ours)
                assertEquals(smallText, smallConflict.incoming)
                conflict(largeBlob)
                val error = assertFailsWith<IllegalArgumentException> { git.mergeConflictInputs(source.name) }
                assertContains(error.message ?: "", "512 KiB source limit")
                val index = repo.readDirCache()
                assertEquals(listOf(1,2,3), (0 until index.entryCount).map { index.getEntry(it).stage })
                assertEquals(largeBlob, index.getEntry(2).objectId)
                assertEquals(large, repo.resolve("HEAD")?.name)
            }
            assertEquals(smallText, source.readText())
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
