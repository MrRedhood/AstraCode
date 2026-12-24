package com.astracode.app

import androidx.compose.runtime.*
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class BlueprintActivityUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun actualBusyStateControlsTheStripAndReducedMotionRemovesAnimation() {
        val busy=mutableStateOf(false)
        val motion=mutableStateOf(false)
        compose.setContent {
            AstraCodeTheme {
                CompositionLocalProvider(LocalAstraMotionAllowed provides motion.value) {
                    BlueprintActivityStrip(busy.value,"Running command",tag="test-activity")
                }
            }
        }
        compose.onNodeWithTag("test-activity").assertDoesNotExist()
        compose.runOnIdle{busy.value=true}
        compose.onNodeWithTag("test-activity").assertIsDisplayed()
        compose.onNodeWithTag("test-activity-motion").assertDoesNotExist()
        compose.runOnIdle{motion.value=true}
        compose.onNodeWithTag("test-activity-motion").assertIsDisplayed()
        compose.runOnIdle{busy.value=false}
        compose.onNodeWithTag("test-activity").assertDoesNotExist()
        compose.onNodeWithTag("test-activity-motion").assertDoesNotExist()
    }
}
