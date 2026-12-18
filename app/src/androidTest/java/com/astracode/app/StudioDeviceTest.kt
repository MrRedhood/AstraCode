package com.astracode.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.astracode.connectors.WorkspaceGit
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class StudioDeviceTest {
    @Test fun deviceBuildCopiesBytesAndOmitsRecoveryFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "phone-build").toFile()
        val archive = File.createTempFile("bundle", ".zip", context.cacheDir)
        try {
            root.resolve("src").mkdirs()
            root.resolve("src/Main.kt").writeText("fun main() = Unit")
            root.resolve(".env").writeText("excluded")
            root.resolve("private.jks").writeText("excluded")
            root.resolve("gradlew").writeText("echo test")
            root.resolve(".astracode-trash").mkdirs()
            root.resolve(".astracode-trash/Old.kt").writeText("deleted")
            FileManagementSystem(root.toPath()).use { storage ->
                runBlocking { snapshotForBuild(storage, archive) }
            }
            ZipFile(archive).use {
                assertEquals(setOf("src/Main.kt", "gradlew"), it.entries().asSequence().map { e -> e.name }.toSet())
            }
        } finally { root.deleteRecursively(); archive.delete() }
    }

    @Test fun localGitCommitsASavedFileOnAndroid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "git-project").toFile()
        try {
            val git = WorkspaceGit(root)
            git.initialize()
            root.resolve("Code.kt").writeText("val a = 1")
            git.stage("Code.kt")
            val hash = git.commit(git.summary(), "Test", "dev@example.org", "Add code")
            assertEquals(hash, git.summary().head)
            assertEquals(emptyList<String>(), git.summary().changed)
        } finally { root.deleteRecursively() }
    }

    @Test fun modelChoicesRemainIndependentAcrossThreads() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("route_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val first = ChatRoute(com.astracode.connectors.AiProvider.GROQ, "alpha")
        val second = ChatRoute(com.astracode.connectors.AiProvider.GROQ, "beta", LocalAgent.ANTIGRAVITY)
        first.persist(prefs, "one")
        second.persist(prefs, "two")
        assertEquals(first, ChatRoute.read(prefs, "one"))
        assertEquals(second, ChatRoute.read(prefs, "two"))
        assertEquals(first.model, prefs.getString("model_groq", null))
    }
}
