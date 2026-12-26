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

    @Test fun optionalWhitespaceCheckDoesNotTrustTruncatedOrUnreadableTextAndChecksPlusPrefixedLines() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"basic-git-check").toFile()
        try {
            val git=WorkspaceGit(root);git.initialize()
            val hooks=GitProHooks(context,root);hooks.set(true,false)
            val source=root.resolve("Main.txt")
            source.writeText("a".repeat(64001)+" \n");git.stage(source.name)
            val incomplete=runCatching{hooks.beforeCommit(git,git.summary())}.exceptionOrNull()
            assertTrue(incomplete?.message.orEmpty().contains("smaller staged patch"))
            assertNull(git.summary().head)
            git.unstage(source.name)
            source.writeBytes(byteArrayOf(0,-1));git.stage(source.name)
            val unreadable=runCatching{hooks.beforeCommit(git,git.summary())}.exceptionOrNull()
            assertTrue(unreadable?.message.orEmpty().contains("cannot read staged text"))
            assertNull(git.summary().head)
            git.unstage(source.name)
            // This is literal source text, not a truncation receipt.
            source.writeText("[Truncated]\n");git.stage(source.name)
            hooks.beforeCommit(git,git.summary())
            val original=git.commit(git.summary(),"Test","test@example.org","Original")
            // An added line that itself starts with '++' is not a patch header.
            source.writeText("++item \n");git.stage(source.name)
            val whitespace=runCatching{hooks.beforeCommit(git,git.summary())}.exceptionOrNull()
            assertTrue(whitespace?.message.orEmpty().contains("trailing whitespace"))
            assertEquals(original,git.summary().head)
            assertEquals("++item \n",source.readText())
            // Tracked binary modifications produce header-only JGit patches
            // but are not complete text checks. A pure deletion adds no bytes.
            source.writeBytes(byteArrayOf(0,1));git.stage(source.name)
            val binaryHead=git.commit(git.summary(),"Test","test@example.org","Binary fixture")
            source.writeBytes(byteArrayOf(0,2));git.stage(source.name)
            val binary=runCatching{hooks.beforeCommit(git,git.summary())}.exceptionOrNull()
            assertTrue(binary?.message.orEmpty().contains("cannot read staged text"))
            assertEquals(binaryHead,git.summary().head)
            assertTrue(source.delete());git.stage(source.name)
            hooks.beforeCommit(git,git.summary())
            assertEquals(binaryHead,git.summary().head)
        } finally { root.deleteRecursively() }
    }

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
        val savedSource = "class SavedSource\n// @@ literal text is not a patch"
        source.writeText(savedSource)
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
                    compose.onAllNodesWithText(savedSource).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Saved working copy · untracked").assertIsDisplayed()
                compose.onNodeWithText("Side by side").assertDoesNotExist()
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
                // The preceding denial adds a status row and can move the icon
                // during layout on slower emulators. Invoke the exact enabled
                // accessibility action, not a potentially shifted coordinate.
                compose.onNodeWithContentDescription("Stage Main.kt").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.runOnIdle { assertEquals("Stage action must acquire the gate",2,begins.get()) }
                compose.waitUntil(25_000) {
                    finishes.get()==1 && compose.onAllNodesWithContentDescription("Unstage Main.kt").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(listOf("Main.kt"),git.summary().staged)
                assertEquals(savedSource,source.readText())
                compose.onNodeWithText("Main.kt").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Staged file · first commit").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(savedSource).assertExists()
                compose.onNodeWithText("Side by side").assertDoesNotExist()
                compose.onNodeWithText("Close").performClick()
                compose.onNodeWithContentDescription("Unstage Main.kt").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.runOnIdle { assertEquals("Unstage action must acquire the gate",3,begins.get()) }
                compose.waitUntil(25_000) {
                    finishes.get()==2 && compose.onAllNodesWithContentDescription("Stage Main.kt").fetchSemanticsNodes().isNotEmpty()
                }
                assertTrue(git.summary().staged.isEmpty())
                assertEquals(3,begins.get())
                assertEquals(savedSource,source.readText())
            } finally {
                compose.runOnIdle { visible.value = false }
                compose.waitForIdle()
            }
        }
        root.deleteRecursively()
    }
}
