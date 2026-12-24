package com.astracode.app

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class ScreenRegressionUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun offlineBaselineSurvivesReopeningAndFlagsAChangedImage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "regression-fixture-" + java.util.UUID.randomUUID()
        val records = ProjectRecords(context,workspace)
        val first = Bitmap.createBitmap(48,64,Bitmap.Config.ARGB_8888).apply { eraseColor(0xff000000.toInt()) }
        val second = Bitmap.createBitmap(48,64,Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
        val panel = mutableIntStateOf(0)
        try {
            compose.setContent {
                AstraCodeTheme {
                    Column {
                        val state = panel.intValue
                        if (state >= 0) {
                            val reference = if (state == 0) first else null
                            ScreenRegressionBench(workspace,reference,if (reference == null) second else first,false)
                        }
                    }
                }
            }
            compose.waitUntil(15_000) {
                runCatching {
                    compose.onNodeWithTag("save-screen-baseline").assertIsEnabled()
                }.isSuccess
            }
            compose.onNodeWithTag("save-screen-baseline").performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("Within threshold · 0.00% changed samples").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("screen-regression-result").assertIsDisplayed()
            // Exercise an actual panel close and settle before reopening rather
            // than replacing keyed composition groups in a single frame.
            compose.runOnIdle { panel.intValue = -1 }
            compose.waitForIdle()
            compose.onNodeWithTag("save-screen-baseline").assertDoesNotExist()
            compose.runOnIdle { panel.intValue = 1 }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("Review · above threshold · 100.00% changed samples").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("screen-regression-result").assertIsDisplayed()
            // Exercise actual panel disposal while the test activity is alive;
            // only clear persistence after effects and composition have settled.
            compose.runOnIdle { panel.intValue = -1 }
            compose.waitForIdle()
            compose.onNodeWithTag("screen-regression-result").assertDoesNotExist()
        } finally { records.save("screen-regression", emptyMap()) }
    }
}
