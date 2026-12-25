package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.WorkspaceGit
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class BasicGitSafetyUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun ordinaryGitAllowsReadOnlyReviewButGatesEveryIndexMutation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"basic-git-safety").toFile()
        val dirty = mutableStateOf(true)
        val allowed = mutableStateOf(false)
        val leased = mutableStateOf(false)
        val visible = mutableStateOf(true)
        val begins = AtomicInteger()
        val finishes = AtomicInteger()
        val git = WorkspaceGit(root)
        git.initialize()
        val source = root.resolve("Main.kt")
        source.writeText("class SavedSource")
        FileManagementSystem(root.toPath()).use { storage ->
            val gate = GitProMutationGate(tryBegin = {
                begins.incrementAndGet()
                if (!allowed.value || leased.value) false
                else { leased.value = true; true }
            }, finish = { leased.value = false; finishes.incrementAndGet() })
            try {
                compose.setContent {
                    AstraCodeTheme {
                        if (visible.value) Column(Modifier.verticalScroll(rememberScrollState())) {
                            SourceControl(storage,dirty.value,mutationGate=gate,mutationBusy=leased.value)
                        }
                    }
                }
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithContentDescription("Stage Main.kt").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithContentDescription("Stage Main.kt").performScrollTo().assertIsNotEnabled()
                compose.onNodeWithText("Main.kt").performScrollTo().assertIsDisplayed()
                    .assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("class SavedSource").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Close").performClick()
                assertTrue(git.summary().staged.isEmpty())
                assertEquals(0,begins.get())

                compose.runOnIdle { dirty.value = false }
                compose.onNodeWithContentDescription("Stage Main.kt").performScrollTo().assertIsEnabled().performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Save open drafts and finish other managed workspace tasks",substring=true).fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(1,begins.get())
                assertEquals(0,finishes.get())
                assertTrue(git.summary().staged.isEmpty())

                compose.runOnIdle { allowed.value = true }
                compose.onNodeWithContentDescription("Stage Main.kt").performScrollTo().assertIsEnabled().performClick()
                compose.waitUntil(10_000) {
                    finishes.get()==1 && compose.onAllNodesWithContentDescription("Unstage Main.kt").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(listOf("Main.kt"),git.summary().staged)
                assertEquals("class SavedSource",source.readText())
                compose.onNodeWithContentDescription("Unstage Main.kt").performScrollTo().assertIsEnabled().performClick()
                compose.waitUntil(10_000) {
                    finishes.get()==2 && compose.onAllNodesWithContentDescription("Stage Main.kt").fetchSemanticsNodes().isNotEmpty()
                }
                assertTrue(git.summary().staged.isEmpty())
                assertEquals(3,begins.get())
                assertEquals("class SavedSource",source.readText())
            } finally {
                compose.runOnIdle { visible.value = false }
                compose.waitForIdle()
            }
        }
        root.deleteRecursively()
    }
}
