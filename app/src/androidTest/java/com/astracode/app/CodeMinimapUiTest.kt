package com.astracode.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CodeMinimapUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun dragsAndAccessibleJumpsReachRealLines() {
        var selected = 0
        composeRule.setContent {
            AstraCodeTheme {
                Box(Modifier.height(200.dp)) {
                    CodeMap((1..20).joinToString("\n") { "println($it)" }, 0) { selected = it }
                }
            }
        }
        val map = composeRule.onNodeWithTag("editor-map")
        map.performTouchInput {
            down(Offset(center.x,height * .15f))
            moveTo(Offset(center.x,height * .55f))
            moveTo(Offset(center.x,height * .97f))
            up()
        }
        composeRule.runOnIdle { assertEquals(20,selected) }
        map.performSemanticsAction(SemanticsActions.SetProgress) { jump -> jump(5f) }
        composeRule.runOnIdle { assertEquals(5,selected) }
    }

    @Test fun lowMemorySuppressesOptionalEditorMinimapWithoutChangingDraft(){
        val low=androidx.compose.runtime.mutableStateOf(false)
        composeRule.setContent{
            AstraCodeTheme{
                Box(Modifier.requiredWidth(400.dp).height(480.dp)){
                    EditorFrame("Demo.kt","fun demo() = 1",0,false,"","",emptyList(),
                        openIssue={},go={},jump={},sourceTools={},compactMinimap=true,suppressMinimap=low.value,
                        explorer={}){androidx.compose.material3.Text("editor draft fixture")}
                }
            }
        }
        composeRule.onNodeWithTag("editor-map").assertExists()
        composeRule.runOnIdle{low.value=true}
        composeRule.onNodeWithTag("editor-map").assertDoesNotExist()
        composeRule.runOnIdle{low.value=false}
        composeRule.onNodeWithTag("editor-map").assertExists()
    }

}
