package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class GradleAlignmentUiTest {
    @get:Rule val compose = createComposeRule()

    private fun completedTask(run:DevelopmentRun,title:String){
        assertNull("Previous task still owns the development service before $title",DevelopmentService.stopRun)
        val before=run.status
        compose.onNodeWithText(title,substring=false).performScrollTo().assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        try{
            compose.waitUntil(15_000){!run.active&&run.status!=before}
        }catch(error:ComposeTimeoutException){
            throw AssertionError("$title did not settle: status=${run.status}, active=${run.active}, serviceOwner=${DevelopmentService.stopRun!=null}, pendingReview=${run.gate.pending!=null}",error)
        }
        assertEquals("Completed · $title",run.status)
        assertNull("Development service ownership did not clear after $title",DevelopmentService.stopRun)
    }

    @Test fun actualIntegrityWatchReportsChangedFileAndStaysQuietWhenResultUnchanged() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "integrity-watch-fixture").toFile()
        val file = root.resolve("Important.kt").apply { writeText("val value = 1") }
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val id = UUID.randomUUID().toString()
                val run = DevelopmentRun(context,id,storage,context.getSharedPreferences("integrity-fixture",Context.MODE_PRIVATE),
                    ExtensionShelf(context,id),Mutex()).apply { loaded = true }
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        run.records.save("important-file-baseline",makeIntegrityBaseline(listOf("Important.kt")) { readIntegrityText(storage,it) })
                    }
                    run.configureBench(mapOf("integrityWatch" to "on"))
                    run.checkIntegrityWatch(60_000L)
                    assertEquals("All 1 recorded fingerprints unchanged.",run.benchSettings["integrityWatchResult"])
                    val originalTimestamp = file.lastModified()
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        file.writeText("val value = 2")
                        check(file.setLastModified(originalTimestamp))
                    }
                    run.checkIntegrityWatch(120_000L)
                    assertEquals("Important.kt · Changed",run.benchSettings["integrityWatchResult"])
                    val previous = run.events.size
                    run.checkIntegrityWatch(180_000L)
                    assertEquals(previous,run.events.size)
                    assertEquals("180000",run.benchSettings["integrityWatchTime"])
                    run.configureBench(mapOf("integrityWatch" to "off"))
                    run.checkIntegrityWatch(240_000L)
                    assertEquals("180000",run.benchSettings["integrityWatchTime"])
                    assertEquals("val value = 2",file.readText())
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun credentialScanReadsPrivateWorkspaceButDisplaysOnlyPathAndMatchCount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "secret-scan-ui").toFile()
        val fake = "sk-" + "Q".repeat(25)
        val source = root.resolve(".env").apply { writeText("APP_TOKEN=$fake") }
        val show = mutableStateOf(true)
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val id = UUID.randomUUID().toString()
                val run = DevelopmentRun(context,id,storage,context.getSharedPreferences("secret-scan-fixture",Context.MODE_PRIVATE),
                    ExtensionShelf(context,id),Mutex()).apply { loaded = true }
                try {
                    compose.setContent {
                        AstraCodeTheme {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                if (show.value) ProjectChecks(run,rememberCoroutineScope())
                            }
                        }
                    }
                    compose.onNodeWithText("Project health & dependencies").performClick()
                    completedTask(run,"Scan local credential patterns")
                    compose.waitUntil(15_000) {
                        compose.onAllNodesWithText(".env · 1 match(es)",substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithText(fake,substring = true).assertDoesNotExist()
                    assertEquals("APP_TOKEN=$fake",source.readText())
                } finally {
                    compose.runOnIdle { if(run.active)run.detach();show.value = false }
                    compose.waitForIdle()
                    compose.onNodeWithText("Project health & dependencies").assertDoesNotExist()
                    if(run.active)compose.waitUntil(5_000){!run.active&&DevelopmentService.stopRun==null}
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun sdkMigrationReviewsLiteralChangesWithoutWritingOrChangingMinSdk() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "gradle-migrate-ui").toFile()
        val app = root.resolve("app").apply { mkdirs() }
        val original = "android { compileSdk = 33; defaultConfig { minSdk = 26; targetSdk = 32 } }"
        val script = app.resolve("build.gradle.kts").apply { writeText(original) }
        val show = mutableStateOf(true)
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val id = UUID.randomUUID().toString()
                val run = DevelopmentRun(context,id,storage,context.getSharedPreferences("sdk-migrate-fixture",Context.MODE_PRIVATE),
                    ExtensionShelf(context,id),Mutex()).apply { loaded = true }
                try {
                    compose.setContent {
                        AstraCodeTheme {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                if (show.value) ProjectChecks(run,rememberCoroutineScope())
                            }
                        }
                    }
                    compose.onNodeWithText("Project health & dependencies").performClick()
                    compose.onNodeWithText("Android SDK migration").performScrollTo().performClick()
                    compose.onNodeWithText("New compile SDK").performScrollTo().performTextReplacement("36")
                    compose.onNodeWithText("New target SDK").performScrollTo().performTextReplacement("35")
                    completedTask(run,"Preview Android SDK migration")
                    compose.waitUntil(15_000) {
                        compose.onAllNodesWithText("Review SDK migration.",substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.runOnIdle {
                        assertEquals(original,run.preview.single().before)
                        assertEquals(original.replace("33","36").replace("32","35"),run.preview.single().after)
                    }
                    assertEquals(original,script.readText())
                } finally {
                    compose.runOnIdle { if(run.active)run.detach();show.value = false }
                    compose.waitForIdle()
                    compose.onNodeWithText("Project health & dependencies").assertDoesNotExist()
                    if(run.active)compose.waitUntil(5_000){!run.active&&DevelopmentService.stopRun==null}
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun alignmentEntersRealSourcePreviewAndDoesNotWriteScripts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "gradle-align-ui").toFile()
        val a = "dependencies { implementation(\"demo:lib:1\") }"
        val b = "dependencies { api(\"demo:lib:2\") }"
        root.resolve("a").mkdir()
        root.resolve("b").mkdir()
        root.resolve("a/build.gradle.kts").writeText(a)
        root.resolve("b/build.gradle.kts").writeText(b)
        val show = mutableStateOf(true)
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val id = UUID.randomUUID().toString()
                val run = DevelopmentRun(context, id, storage, context.getSharedPreferences("gradle-alignment-fixture", Context.MODE_PRIVATE),
                    ExtensionShelf(context, id), Mutex()).apply { loaded = true }
                try {
                    compose.setContent {
                        AstraCodeTheme {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                if (show.value) ProjectChecks(run, rememberCoroutineScope())
                            }
                        }
                    }
                    compose.onNodeWithText("Project health & dependencies").performClick()
                    compose.onNodeWithText("group:artifact[:version]").performScrollTo().performTextReplacement("demo:lib")
                    compose.onNodeWithText("New version", substring = true).performScrollTo().performTextReplacement("3")
                    completedTask(run,"Preview mixed-version alignment")
                    compose.waitUntil(15_000) {
                        compose.onAllNodesWithText("Review 2 Gradle script changes.", substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.runOnIdle { assertEquals(listOf("a/build.gradle.kts", "b/build.gradle.kts"), run.preview.map { it.path }) }
                    assertEquals(a, root.resolve("a/build.gradle.kts").readText())
                    assertEquals(b, root.resolve("b/build.gradle.kts").readText())
                } finally {
                    compose.runOnIdle { if(run.active)run.detach();show.value = false }
                    compose.waitForIdle()
                    compose.onNodeWithText("Project health & dependencies").assertDoesNotExist()
                    if(run.active)compose.waitUntil(5_000){!run.active&&DevelopmentService.stopRun==null}
                }
            }
        } finally { root.deleteRecursively() }
    }
}
