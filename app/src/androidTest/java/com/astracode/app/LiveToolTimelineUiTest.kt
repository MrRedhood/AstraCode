package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import android.view.KeyEvent
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LiveToolTimelineUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun exactReviewPagesAndPersistentDecisionsRemainReachableAt240DpLargeText(){
        val gate=ToolGate()
        val request=mutableStateOf(0)
        val answers=mutableStateListOf<Boolean>()
        val first="x".repeat(REVIEW_PAGE_CHARS-1)+"\n"
        val last="FINAL exact replacement\r\n\uD83D\uDE80"
        val short="src/Main.kt\n\nShort exact replacement"
        val cancel="src/Cancel.kt\n\nExact replacement to decline with Back"
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                AstraCodeTheme{
                    LaunchedEffect(request.value){
                        if(request.value>0)answers+=gate.review("Review edit",
                            when(request.value){1->first+last;2->short;else->cancel},"Apply edit")
                    }
                    gate.pending?.let{ReviewTool(it,maximumWidth=240.dp)}
                }
            }
        }
        compose.runOnIdle{request.value=1}
        compose.waitUntil(5_000){compose.onAllNodesWithTag("tool-review-dialog").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("tool-review-page").assertTextEquals("Page 1 of 2")
        compose.onNodeWithTag("tool-review-body").assertIsDisplayed().assertTextEquals(first)
        val decline=compose.onNodeWithTag("tool-review-decline").assertIsDisplayed().assertIsEnabled()
        val approve=compose.onNodeWithTag("tool-review-approve").assertIsDisplayed().assertIsEnabled()
        val d=decline.getUnclippedBoundsInRoot();val a=approve.getUnclippedBoundsInRoot()
        assertTrue(d.right-d.left>=48.dp&&d.bottom-d.top>=48.dp&&a.right-a.left>=48.dp&&a.bottom-a.top>=48.dp)
        assertTrue("The two choices have independent nonoverlapping touch bounds",d.bottom<=a.top+1.dp)
        val next=compose.onNodeWithContentDescription("Next review page")
        val previous=compose.onNodeWithContentDescription("Previous review page")
        previous.assertIsNotEnabled()
        next.assertIsDisplayed().assertIsEnabled().performTouchInput{click()}
        compose.onNodeWithTag("tool-review-page").assertTextEquals("Page 2 of 2")
        compose.onNodeWithTag("tool-review-body").assertIsDisplayed().assertTextEquals(last)
        next.assertIsNotEnabled()
        compose.runOnIdle{assertTrue(answers.isEmpty());assertTrue(gate.pending!=null)}
        previous.assertIsDisplayed().assertIsEnabled().performTouchInput{click()}
        compose.onNodeWithTag("tool-review-body").assertTextEquals(first)
        next.performTouchInput{click()}
        compose.onNodeWithTag("tool-review-body").assertTextEquals(last)
        decline.assertIsDisplayed().performTouchInput{click()}
        compose.waitUntil(5_000){answers.toList()==listOf(false)&&gate.pending==null}
        // A short request has no pagination burden and a new explicit approval
        // resolves exactly its own deferred, not the previous declined request.
        compose.runOnIdle{request.value=2}
        compose.waitUntil(5_000){compose.onAllNodesWithTag("tool-review-body").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("tool-review-page").assertDoesNotExist()
        compose.onNodeWithTag("tool-review-body").assertIsDisplayed().assertTextEquals(short)
        approve.assertIsDisplayed().assertIsEnabled().assertTextContains("Apply edit").performTouchInput{click()}
        compose.waitUntil(5_000){answers.toList()==listOf(false,true)&&gate.pending==null}
        // System Back must remain a safe decline, never a default approval.
        compose.runOnIdle{request.value=3}
        compose.waitUntil(5_000){compose.onAllNodesWithTag("tool-review-dialog").fetchSemanticsNodes().isNotEmpty()}
        val review=compose.onNodeWithTag("tool-review-dialog").assertIsDisplayed()
        compose.onNodeWithTag("tool-review-body").assertIsDisplayed().assertTextEquals(cancel)
        decline.assertIsDisplayed().assertIsEnabled()
        approve.assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle{
            assertEquals(listOf(false,true),answers.toList())
            assertEquals(cancel,gate.pending?.body)
            assertTrue(gate.pending?.decision?.isCompleted==false)
        }
        // Espresso.pressBack() can select the unfocused Activity decor behind
        // this Dialog (API 36). Resolve this exact Compose root's Android View,
        // require real window focus, and send the system key to that window.
        val reviewView=(review.fetchSemanticsNode().root as ViewRootForTest).view
        compose.waitUntil(5_000){
            compose.runOnUiThread{reviewView.isAttachedToWindow&&reviewView.hasWindowFocus()}
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5_000){answers.toList()==listOf(false,true,false)&&gate.pending==null}
        compose.onNodeWithTag("tool-review-dialog").assertDoesNotExist()
    }

    @Test fun liveCommandFileAndSkillRowsExpandIndependentlyWithoutRawResults() {
        val events = mutableStateOf(listOf(MessageActivity(ActivityKind.COMMAND,"gradle · Exit 0",39,true,operationLabel = "Run in terminal")))
        var selected = ""
        compose.setContent {
            AstraCodeTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { ChatTrace(events.value, openFile = { selected = it }, live = true) }
            }
        }
        compose.onNodeWithTag("live-work-timeline").performClick()
        compose.onNodeWithTag("chat-tool-action-0").performScrollTo().performClick()
        compose.onNodeWithText("Raw command output is not stored in this timeline.").assertExists()
        compose.runOnIdle {
            events.value = events.value + listOf(
                MessageActivity(ActivityKind.EDITED,"src/One.kt",20,true,operationLabel = "Write file"),
                MessageActivity(ActivityKind.OTHER,"Local project guide",12,true,operationLabel = "Read skill"))
        }
        compose.onNodeWithTag("chat-tool-action-1").performScrollTo().performClick()
        compose.onNodeWithText("Open recorded file").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("src/One.kt", selected) }
        compose.onNodeWithTag("chat-tool-action-2").performScrollTo().performClick()
        compose.onNodeWithText("Read skill · Reported complete").assertExists()
        compose.onNodeWithTag("chat-tool-detail-1").assertDoesNotExist()
    }
}
