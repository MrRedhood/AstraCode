package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ManagedWorkspacePathsTest {
    private fun id()="managed-"+UUID.randomUUID()

    @Test fun missingSavedWorkspaceNeverRecreatesUntilExplicitAllocation() {
        val files=Files.createTempDirectory("managed-workspace-missing").toRealPath()
        try {
            val project=id()
            val expected=files.resolve("named-workspaces").resolve(project)
            assertTrue(runCatching { openExistingManagedWorkspace(files,project) }.isFailure)
            assertTrue(runCatching { FileManagementSystem(expected,createRoot=false) }.isFailure)
            assertFalse(Files.exists(expected,NOFOLLOW_LINKS))
            assertFalse(Files.exists(expected.parent,NOFOLLOW_LINKS))
            assertFalse(deleteManagedWorkspaceTree(files,project))
            assertFalse(Files.exists(expected.parent,NOFOLLOW_LINKS))

            val target=newManagedWorkspacePath(files,project)
            Files.createDirectory(target)
            openExistingManagedWorkspace(files,project).use { storage ->
                assertEquals(target,storage.rootDirectory)
                storage.writeText("Main.kt","class Saved")
            }
            assertTrue(runCatching { newManagedWorkspacePath(files,project) }.isFailure)
            assertEquals("class Saved",target.resolve("Main.kt").toFile().readText())
            assertTrue(deleteManagedWorkspaceTree(files,project))
            assertFalse(Files.exists(target,NOFOLLOW_LINKS))
        }finally{files.toFile().deleteRecursively()}
    }

    @Test fun siblingAndParentLinksCannotOpenOrDeleteForeignProject() {
        val files=Files.createTempDirectory("managed-workspace-links").toRealPath()
        val foreign=Files.createTempDirectory("managed-workspace-foreign").toRealPath()
        try {
            val siblingId=id()
            val sibling=newManagedWorkspacePath(files,siblingId)
            Files.createDirectory(sibling)
            val original=sibling.resolve("Original.kt")
            Files.write(original,"original bytes".toByteArray())
            val linkedId=id()
            val linked=files.resolve("named-workspaces").resolve(linkedId)
            org.junit.Assume.assumeTrue(runCatching{Files.createSymbolicLink(linked,sibling)}.isSuccess)
            assertTrue(runCatching{openExistingManagedWorkspace(files,linkedId)}.isFailure)
            assertTrue(runCatching{deleteManagedWorkspaceTree(files,linkedId)}.isFailure)
            assertEquals("original bytes",original.toFile().readText())
            assertTrue(Files.isSymbolicLink(linked))
            Files.delete(linked)

            val ordinaryId=id()
            val ordinary=newManagedWorkspacePath(files,ordinaryId)
            Files.createDirectory(ordinary)
            Files.write(ordinary.resolve("Own.kt"),"own bytes".toByteArray())
            Files.createSymbolicLink(ordinary.resolve("outside"),sibling)
            assertTrue(deleteManagedWorkspaceTree(files,ordinaryId))
            assertFalse(Files.exists(ordinary,NOFOLLOW_LINKS))
            assertEquals("original bytes",original.toFile().readText())

            // A redirected managed parent must be rejected before allocation,
            // even when the target itself is a normal directory.
            assertTrue(deleteManagedWorkspaceTree(files,siblingId))
            Files.delete(files.resolve("named-workspaces"))
            val externalId=id()
            val external=foreign.resolve(externalId)
            Files.createDirectory(external)
            Files.write(external.resolve("foreign.txt"),"do not touch".toByteArray())
            Files.createSymbolicLink(files.resolve("named-workspaces"),foreign)
            val freshId=id()
            assertTrue(runCatching{newManagedWorkspacePath(files,freshId)}.isFailure)
            assertTrue(runCatching{openExistingManagedWorkspace(files,externalId)}.isFailure)
            assertTrue(runCatching{deleteManagedWorkspaceTree(files,externalId)}.isFailure)
            assertFalse(Files.exists(foreign.resolve(freshId),NOFOLLOW_LINKS))
            assertEquals("do not touch",external.resolve("foreign.txt").toFile().readText())
            Files.delete(files.resolve("named-workspaces"))
        }finally{
            // Fixture cleanup also never follows links.
            listOf(files,foreign).forEach{root->
                if(Files.exists(root,NOFOLLOW_LINKS))Files.walk(root).use{paths->
                    paths.sorted(java.util.Comparator.reverseOrder<java.nio.file.Path>()).forEach{Files.deleteIfExists(it)}
                }
            }
        }
    }
}
