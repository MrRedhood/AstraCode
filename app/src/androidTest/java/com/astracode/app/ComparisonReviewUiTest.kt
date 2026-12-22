package com.astracode.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class ComparisonReviewUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsIndependentResponsesAndPatchesWithoutCallingThemExecuted() {
        compose.setContent {
            AstraCodeTheme {
                ComparisonReviewDialog(listOf(
                    ComparedReply("Coder · Model A", "Answer A", listOf("+Patch A"), false),
                    ComparedReply("Review · Model B", "Answer B", emptyList(), false),
                )) {}
            }
        }
        compose.onNodeWithText("Review comparison").assertIsDisplayed()
        compose.onNodeWithText("Answer A").assertIsDisplayed()
        compose.onNodeWithText("Answer B").assertIsDisplayed()
        compose.onNodeWithText("Proposed patches").performClick()
        compose.onNodeWithText("+Patch A").assertIsDisplayed()
        compose.onNodeWithText("No complete diff block found in this preview.").assertIsDisplayed()
        compose.onNodeWithText("No patches were applied", substring = true).assertIsDisplayed()
    }
}
