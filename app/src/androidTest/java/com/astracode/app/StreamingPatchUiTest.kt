package com.astracode.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class StreamingPatchUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun newTokensUpdateAVisibleReadOnlyPatch() {
        val diff = mutableStateOf("-old")
        compose.setContent {
            AstraCodeTheme { StreamingPatchCard(diff.value, streaming = true) }
        }
        compose.onNodeWithText("Live proposed patch").assertIsDisplayed()
        compose.onNodeWithText("-old").assertIsDisplayed()
        compose.runOnIdle { diff.value = "-old\n+new" }
        compose.onNodeWithText("+new").assertIsDisplayed()
        compose.onNodeWithText("Preview only · not applied by this view").assertIsDisplayed()
        compose.onNodeWithText("Review command").assertDoesNotExist()
    }
}
