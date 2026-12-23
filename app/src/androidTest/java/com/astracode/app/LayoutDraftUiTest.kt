package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class LayoutDraftUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun rapidLocalTasksCanFinishAndRestartWithoutAbandoningForegroundStart() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "rapid-development-ui").toFile()
        val id = UUID.randomUUID().toString()
        val prefs = context.getSharedPreferences("rapid-development", Context.MODE_PRIVATE)
        FileManagementSystem(root.toPath()).use { storage ->
            val run = DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply { loaded = true }
            try {
                compose.setContent {
                    AstraCodeTheme {
                        val scope = rememberCoroutineScope()
                        Column {
                            Button(onClick = { run.launch(scope,"Quick local task") { } }, enabled = !run.active) { Text("Run quick task") }
                            Text(run.status)
                        }
                    }
                }
                repeat(3) {
                    compose.onNodeWithText("Run quick task").performClick()
                    compose.waitUntil(15_000) { !run.active && run.status == "Completed · Quick local task" }
                }
                // The platform timeout runs on real time, not Compose's test clock.
                Thread.sleep(6_000)
                compose.waitForIdle()
                assertTrue(DevelopmentService.stopRun == null)
            } finally {
                compose.runOnIdle { run.detach() }
                compose.waitForIdle()
                root.deleteRecursively()
            }
        }
    }

    @Test fun restoresPrivateDraftAfterUnmountAndNeverSharesItWithAnotherWorkspace() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "layout-draft-ui").toFile()
        val firstPath = root.resolve("first").apply { mkdirs() }
        val secondPath = root.resolve("second").apply { mkdirs() }
        val current = mutableStateOf<DevelopmentRun?>(null)
        FileManagementSystem(firstPath.toPath()).use { first ->
            FileManagementSystem(secondPath.toPath()).use { second ->
                val prefs = context.getSharedPreferences("layout-draft-fixture", Context.MODE_PRIVATE)
                val id = UUID.randomUUID().toString()
                val otherId = UUID.randomUUID().toString()
                fun session(workspace: String, storage: FileManagementSystem) =
                    DevelopmentRun(context, workspace, storage, prefs, ExtensionShelf(context, workspace), Mutex())
                        .apply { loaded = true }
                val original = session(id, first)
                val initialFiles = first.listDirectory("").map { it.path }
                current.value = original
                try {
                    compose.setContent {
                        AstraCodeTheme {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                current.value?.let { LayoutDesigner(it, rememberCoroutineScope()) { } }
                            }
                        }
                    }
                    compose.onNodeWithText("New Android layout").performClick()
                    compose.onNodeWithText("+ TextView").performClick()
                    compose.onNodeWithText("Label").performScrollTo().performTextReplacement("Private title")
                    compose.onNodeWithText("Save draft").performScrollTo().performClick()
                    compose.waitUntil(15_000) {
                        compose.onAllNodesWithText("Private draft saved.", substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    assertTrue(original.records.read("android-layout-draft").isNotEmpty())
                    assertTrue(first.listDirectory("").map { it.path } == initialFiles)
                    compose.runOnIdle { current.value = null }
                    compose.waitForIdle()
                    compose.runOnIdle { current.value = session(otherId, second) }
                    compose.onNodeWithText("New Android layout").performClick()
                    compose.onNodeWithText("Restore draft").performClick()
                    compose.waitUntil(15_000) {
                        compose.onAllNodesWithText("No saved draft for this workspace.").fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithText("Private title", substring = true).assertDoesNotExist()
                    compose.runOnIdle { current.value = session(id, first) }
                    compose.onNodeWithText("New Android layout").performClick()
                    compose.onNodeWithText("Restore draft").performClick()
                    compose.waitUntil(15_000) {
                        compose.onAllNodesWithText("Private draft restored.").fetchSemanticsNodes().isNotEmpty()
                    }
                    assertTrue(compose.onAllNodesWithText("Private title", substring = true).fetchSemanticsNodes().isNotEmpty())
                    assertTrue(first.listDirectory("").map { it.path } == initialFiles)
                } finally {
                    compose.runOnIdle { current.value = null }
                    compose.waitForIdle()
                    original.records.save("android-layout-draft", emptyMap())
                    root.deleteRecursively()
                }
            }
        }
    }
}
