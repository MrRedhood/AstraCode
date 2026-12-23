package com.astracode.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class ComparisonReviewUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsPairedObservedTestEvidenceSeparatelyFromModelClaims() {
        val a=com.astracode.connectors.AiComparisonTestEvidence("a".repeat(40),"b".repeat(64),"c".repeat(64),1,"0",123)
        val b=a.copy(patchSha256="d".repeat(64),candidateExit="1")
        compose.setContent {
            AstraCodeTheme {
                ComparisonReviewDialog(listOf(
                    ComparedReply("A","Model claimed tests",emptyList(),false,a),
                    ComparedReply("B","Model claimed tests",emptyList(),false,b))) {}
            }
        }
        compose.onNodeWithText("Test results").performClick()
        compose.onNodeWithText("Same paired test run",substring=true).assertIsDisplayed()
        compose.onNodeWithText("Passed · exit 0").assertIsDisplayed()
        compose.onNodeWithText("Failed · exit 1").assertIsDisplayed()
    }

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
