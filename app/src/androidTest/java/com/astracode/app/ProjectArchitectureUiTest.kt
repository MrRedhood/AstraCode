package com.astracode.app

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ProjectArchitectureUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun localSnapshotIsPrivateByDefaultAndCanBeForgotten() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val key = "architecture-fixture-" + java.util.UUID.randomUUID()
        val prefs = context.getSharedPreferences("architecture-fixture",Context.MODE_PRIVATE)
        val memory = ProjectArchitectureMemory(context,key)
        val settings = AstraWorkspaceSettings(prefs,key)
        memory.save(indexProjectArchitecture(listOf("app/build.gradle.kts"),100L))
        val show = mutableStateOf(true)
        try {
            assertFalse(settings.options.shareArchitectureMemory)
            val expected = "Directories with recognized build files: app."
            assertTrue(requireNotNull(memory.read()).facts.contains(expected))
            compose.setContent {
                AstraCodeTheme {
                    if (show.value) ProjectArchitectureDialog(memory,settings.options.shareArchitectureMemory,
                        change = { settings.save(settings.options.copy(shareArchitectureMemory = it)) }, close = {})
                }
            }
            compose.onNodeWithText("Project architecture memory").assertIsDisplayed()
            compose.waitUntil(15_000) {
                listOf(expected,"Could not read the local architecture snapshot.").any { text ->
                    compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
                }
            }
            compose.onNodeWithText(expected).assertIsDisplayed()
            compose.onNodeWithTag("include-architecture-memory").assertIsEnabled()
            compose.onNodeWithTag("include-architecture-memory").performClick()
            compose.runOnIdle { assertTrue(AstraWorkspaceSettings(prefs,key).options.shareArchitectureMemory) }
            compose.onNodeWithTag("clear-architecture-memory").performClick()
            compose.waitUntil(10_000) { !settings.options.shareArchitectureMemory }
            assertNull(memory.read())
        } finally {
            compose.runOnIdle { show.value = false }
            compose.waitForIdle()
            memory.remove()
            prefs.edit().clear().commit()
        }
    }
}
