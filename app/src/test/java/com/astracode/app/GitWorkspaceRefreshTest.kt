package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.nio.file.LinkOption

class GitWorkspaceRefreshTest {
    @Test fun nativeSameSizeWriteAndRemovalRefreshOnlyActualChangedOpenBuffers(){
        val root=Files.createTempDirectory("astra-git-refresh").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.writeText("change.txt","before")
                storage.writeText("gone.txt","gone")
                storage.writeText("same.txt","keep")
                storage.writeText("closed.txt","old")
                val prior=mapOf("change.txt" to storage.readText("change.txt").text,"gone.txt" to "gone","same.txt" to "keep")
                val target=root.resolve("change.txt").toPath()
                val stamp=Files.getLastModifiedTime(target)
                Files.write(target,"after!".toByteArray())
                Files.setLastModifiedTime(target,stamp)
                assertEquals(stamp,Files.getLastModifiedTime(target))
                Files.delete(root.resolve("gone.txt").toPath())
                root.resolve("closed.txt").writeText("new")
                val changes=gitRefreshOpenFiles(storage,prior)
                assertEquals(mapOf("change.txt" to ActivityKind.EDITED,"gone.txt" to ActivityKind.DELETED),changes)
                assertEquals("after!",storage.readText("change.txt").text)
            }
        }finally{root.deleteRecursively()}
    }
}
