package com.astracode.app

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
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
        try {
            assertFalse(store.keepsOlderUserExcerpts(workspace))
            compose.setContent {
                AstraCodeTheme { OlderChatMemoryDialog(store,workspace,thread = null,close = {}) }
            }
            val control = compose.onNodeWithTag("toggle-older-chat-memory")
            compose.waitUntil(5000) { runCatching { control.assertIsEnabled() }.isSuccess }
            control.performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Turn off and erase excerpts").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(store.keepsOlderUserExcerpts(workspace))
            control.performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Keep older chat excerpts").fetchSemanticsNodes().isNotEmpty() }
            assertFalse(store.keepsOlderUserExcerpts(workspace))
        } finally {
            store.setOlderUserExcerpts(workspace,false)
            store.close()
        }
    }
}
