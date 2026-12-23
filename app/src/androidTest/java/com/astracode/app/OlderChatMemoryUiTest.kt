package com.astracode.app

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationStore
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OlderChatMemoryUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun userCanEnableAndForgetOlderChatMemoryWithoutAnApi() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "older-memory-" + java.util.UUID.randomUUID()
        val store = AiConversationStore(context)
        val visible = mutableStateOf(true)
        try {
            assertFalse(store.keepsOlderUserExcerpts(workspace))
            compose.setContent {
                AstraCodeTheme { if (visible.value) OlderChatMemoryDialog(store,workspace,thread = null,close = {}) }
            }
            val control = compose.onNodeWithTag("toggle-older-chat-memory")
            // Wait for asynchronous SQLite work or its visible error, then assert the real enabled state.
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("Could not open older chat memory.").fetchSemanticsNodes().isNotEmpty() ||
                    runCatching { control.assertIsEnabled() }.isSuccess
            }
            compose.onNodeWithText("Could not open older chat memory.").assertDoesNotExist()
            control.assertIsEnabled()
            control.performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithText("Turn off and erase excerpts").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(store.keepsOlderUserExcerpts(workspace))
            control.performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithText("Keep older chat excerpts").fetchSemanticsNodes().isNotEmpty() }
            assertFalse(store.keepsOlderUserExcerpts(workspace))
        } finally {
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            store.setOlderUserExcerpts(workspace,false)
            store.close()
        }
    }
}
