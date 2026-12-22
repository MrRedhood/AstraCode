package com.astracode.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class AstraBotActualActivityUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun announcesRealTypedWorkErrorsAndApprovalsWithoutCelebratingStart() {
        val active = mutableStateOf<MascotToolSignal>(MascotToolSignal.Executing(ChatTool.READ))
        val approval = mutableStateOf(false)
        compose.setContent {
            AstraCodeTheme {
                val face = activeChatMascot(active.value,null,approval.value,false,false,false)
                LiveAction(face,Motion.entries.first(),"Live tool activity","Fixture",null)
            }
        }
        compose.onNodeWithContentDescription("AstraBot, Reading").assertIsDisplayed()
        compose.runOnIdle { active.value = MascotToolSignal.Executing(ChatTool.WRITE) }
        compose.onNodeWithContentDescription("AstraBot, Coding").assertIsDisplayed()
        compose.runOnIdle { approval.value = true }
        compose.onNodeWithContentDescription("AstraBot, Waiting").assertIsDisplayed()
        compose.runOnIdle { approval.value = false; active.value = MascotToolSignal.Finished(ChatTool.WRITE,false) }
        compose.onNodeWithContentDescription("AstraBot, Confused").assertIsDisplayed()
        compose.onNodeWithContentDescription("AstraBot, Happy").assertDoesNotExist()
    }
}
