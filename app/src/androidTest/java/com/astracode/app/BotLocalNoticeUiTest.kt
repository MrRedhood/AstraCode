package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.buildengine.BuildDiagnostic
import com.astracode.buildengine.BuildDiagnosticSeverity
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.WorkspaceAiAssistant
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BotLocalNoticeUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualGuideOpensPermissionAndPersistsProgress(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val bot=BotExperienceStore(BotExperienceStore.preferences(context));val prior=bot.read()
        val guide=context.getSharedPreferences("astra_robot_tutorial_v1",Context.MODE_PRIVATE)
        val oldStep=guide.getInt("step",0);val oldComplete=guide.getBoolean("complete",false)
        val prefs=context.getSharedPreferences("bot-guide-fixture",Context.MODE_PRIVATE)
        prefs.edit().clear().commit();guide.edit().putInt("step",0).putBoolean("complete",false).commit()
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        var show by mutableStateOf(true)
        try{
            bot.save(prior.copy(visible=true,animate=false,showNotices=true))
            compose.setContent{AstraCodeTheme{if(show)AiChatScreen("bot-guide-fixture",assistant=assistant,conversationStore=store,
                preferences=prefs,access=ChatAccess("Main.kt","project",{error("Unexpected tool")},{}))else Text("Done")}}
            compose.onNodeWithTag("astrabot-quick-actions").performClick()
            compose.onNodeWithTag("bot-guide-toggle").performScrollTo().performClick()
            compose.onNodeWithTag("bot-guide-open").performScrollTo().performClick()
            compose.onNodeWithText("AI permissions").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            compose.onNodeWithTag("astrabot-quick-actions").performClick()
            compose.onNodeWithTag("bot-guide-toggle").performScrollTo().performClick()
            compose.onNodeWithTag("bot-guide-next").performScrollTo().performClick()
            compose.runOnIdle{assertEquals(1,guide.getInt("step",-1))}
            compose.onNodeWithText("Open project tasks").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("bot-guide-open").performClick()
            compose.onNodeWithText("Project tasks").assertExists()
        }finally{
            compose.runOnIdle{show=false};compose.waitForIdle();store.close()
            bot.save(prior);guide.edit().putInt("step",oldStep).putBoolean("complete",oldComplete).commit();prefs.edit().clear().commit()
        }
    }
    @Test fun actualFloatingNoticeLinksTypedStatusWithoutExecution(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val bot=BotExperienceStore(BotExperienceStore.preferences(context));val prior=bot.read()
        val prefs=context.getSharedPreferences("bot-local-status-fixture",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val diagnostic=BuildDiagnostic("src/One.kt",4,1,BuildDiagnosticSeverity.ERROR,"fixture","fixture")
        val rows=botNoticeRows(BotBuildNotice(BotBuildState.Failed,1,10),false,null,false,true,listOf(diagnostic))
        var selected:BotNoticeRow?=null;var chatOpened=0
        try{
            bot.save(prior.copy(visible=true,animate=false,showNotices=true,sound=false,haptic=false))
            compose.setContent{AstraCodeTheme{FloatingAiAssistantButton(preferences=prefs,modifier=Modifier.fillMaxSize(),
                noticeRows=rows,onOpenNotice={selected=it},onOpenChat={chatOpened++})}}
            compose.onNodeWithTag("ai-floating-button").performTouchInput{doubleClick()}
            compose.onNodeWithText("Permission review pending").assertIsNotEnabled()
            compose.onNodeWithText("Build failed").performClick()
            compose.runOnIdle{assertEquals(BotNoticeTarget.Build,selected?.target);assertEquals(0,chatOpened)}
            compose.onNodeWithTag("ai-floating-button").performTouchInput{doubleClick()}
            compose.onNodeWithText("Open compiler diagnostic").performClick()
            compose.runOnIdle{assertEquals(diagnostic,selected?.diagnostic);assertEquals(0,chatOpened)}
        }finally{bot.save(prior);prefs.edit().clear().commit()}
    }
    @Test fun renderedStageFollowsRealTypedStatus(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val bot=BotExperienceStore(BotExperienceStore.preferences(context));val prior=bot.read()
        var phase by mutableStateOf(MissionPhase.TEST)
        try{
            bot.save(prior.copy(visible=true,animate=false))
            compose.setContent{AstraCodeTheme{
                val state=MissionState(MissionSpec(),"goal","fixture",phase=phase)
                val pose=missionStagePose(state,true)
                if(pose!=null)AstraBot(mascotFaceForPose(pose),Modifier.fillMaxSize(),pose=pose,active=false)
            }}
            compose.onNode(SemanticsMatcher.expectValue(RobotVisualPoseKey,MascotPose.Testing.name)).assertExists()
            compose.runOnIdle{phase=MissionPhase.REVIEW}
            compose.onNode(SemanticsMatcher.expectValue(RobotVisualPoseKey,MascotPose.Reviewing.name)).assertExists()
            compose.runOnIdle{phase=MissionPhase.DONE}
            compose.onNode(SemanticsMatcher.expectValue(RobotVisualPoseKey,MascotPose.Success.name)).assertDoesNotExist()
        }finally{bot.save(prior)}
    }
}
