package com.astracode.app

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class VoiceMissionDraftUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun recognizerResultNeedsReviewBeforeReplacingMissionDraft() {
        var resultText: String? = null
        var recognizerLaunches = 0
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I,O> onLaunch(requestCode: Int, contract: ActivityResultContract<I,O>, input: I,
                    options: ActivityOptionsCompat?) {
                    assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH,(input as Intent).action)
                    recognizerLaunches++
                    dispatchResult(requestCode,Activity.RESULT_OK,Intent().putStringArrayListExtra(
                        RecognizerIntent.EXTRA_RESULTS,arrayListOf("Build a simple offline timer")
                    ))
                }
            }
        }
        compose.setContent {
            AstraCodeTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    VoiceMissionDraftControl(enabled = true,hasDraft = true) { resultText = it }
                }
            }
        }
        compose.onNodeWithTag("dictate-mission-goal").performClick()
        compose.onNodeWithText("Review spoken mission goal").assertIsDisplayed()
        compose.runOnIdle { assertNull(resultText); assertEquals(1,recognizerLaunches) }
        compose.onNodeWithTag("apply-spoken-mission-goal").performClick()
        compose.runOnIdle { assertEquals("Build a simple offline timer",resultText) }
    }
}
