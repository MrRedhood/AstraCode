package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.WorkspaceAiAssistant
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BotExperienceUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun hiddenRobotKeepsChatActionsAndCriticalPermissionsAccessible(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val botPrefs=BotExperienceStore.preferences(context)
        val bot=BotExperienceStore(botPrefs);val prior=bot.read()
        val prefs=context.getSharedPreferences("bot-privacy-chat-fixture",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store=AiConversationStore(context);val assistant=WorkspaceAiAssistant(context)
        var showChat by mutableStateOf(true)
        try {
            bot.save(prior.copy(visible=false,animate=false,sound=false,haptic=false))
            compose.setContent {
                AstraCodeTheme { if(showChat) AiChatScreen("bot-privacy-fixture",assistant=assistant,conversationStore=store,
                    preferences=prefs,access=ChatAccess("Main.kt","project",{error("No unauthorized tool")},{})) }
            }
            compose.onNodeWithTag("astrabot-quick-actions").assertIsDisplayed().performClick()
            compose.onNodeWithText("AstraBot actions").assertIsDisplayed()
            compose.onNodeWithText("Review permissions").assertIsDisplayed()
            compose.runOnIdle{ assertFalse(BotExperienceStore(botPrefs).read().visible) }
        } finally {
            compose.runOnIdle { showChat=false }
            compose.waitForIdle()
            store.close()
            bot.save(prior)
            prefs.edit().clear().commit()
        }
    }
    @Test fun privacyControlsPersistWhileEditorAndFloatingRemainNavigable(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val botPrefs=BotExperienceStore.preferences(context)
        val bot=BotExperienceStore(botPrefs);val prior=bot.read()
        val prefs=context.getSharedPreferences("bot-privacy-floating-fixture",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        var editorOpened=0;var floatingOpened=0
        var showSettings by mutableStateOf(true)
        try {
            bot.save(prior.copy(visible=true,animate=false,sound=false,haptic=false))
            compose.setContent{
                AstraCodeTheme{
                    if(showSettings){
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){BotExperienceSettingsPanel()}
                    }else{
                        Box(Modifier.fillMaxSize()){
                            EditorMiniAstraBot(EditorMascotState(AstraWorkspaceOptions(),null,null)){editorOpened++}
                            FloatingAiAssistantButton(preferences=prefs,modifier=Modifier.fillMaxSize(),onOpenChat={floatingOpened++})
                        }
                    }
                }
            }
            compose.onNodeWithTag("bot-privacy-visibility").performScrollTo().performClick()
            compose.runOnIdle {
                assertFalse(BotExperienceStore(botPrefs).read().visible)
                showSettings=false
            }
            compose.onNodeWithTag("editor-mini-astrabot").assertIsDisplayed().performClick()
            compose.onNodeWithTag("ai-floating-button").assertIsDisplayed().performClick()
            compose.runOnIdle {
                assertEquals(1,editorOpened);assertEquals(1,floatingOpened)
            }
        }finally{
            bot.save(prior);prefs.edit().clear().commit()
        }
    }
    @Test fun idleSleepAndWakeOnTouchWithoutGazeOrAnimation(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val botPrefs=BotExperienceStore.preferences(context)
        val bot=BotExperienceStore(botPrefs);val prior=bot.read()
        try{
            bot.save(prior.copy(visible=true,animate=false,sleep=true,touchTracking=false))
            val expectedWake=idleEnvironmentPose(botDeviceCondition(context))?:MascotPose.Blink
            compose.mainClock.autoAdvance=false
            compose.setContent{
                AstraCodeTheme{
                    AstraBot(Expression.Blink,Modifier.size(96.dp).testTag("idle-sleep-robot"),
                        active=true,idle=true,idleSequence=emptyList())
                }
            }
            compose.mainClock.advanceTimeBy(60_500)
            compose.onNodeWithTag("idle-sleep-robot")
                .assert(SemanticsMatcher.expectValue(RobotVisualPoseKey,MascotPose.Sleep.name))
            compose.onNodeWithTag("idle-sleep-robot").performTouchInput{click()}
            compose.mainClock.advanceTimeBy(100)
            compose.onNodeWithTag("idle-sleep-robot")
                .assert(SemanticsMatcher.expectValue(RobotVisualPoseKey,expectedWake.name))
        }finally{
            compose.mainClock.autoAdvance=true
            bot.save(prior)
        }
    }
    @Test fun localSwipeAndGazeReflectOnlyIdleAndRealTarget(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val bot=BotExperienceStore(BotExperienceStore.preferences(context));val prior=bot.read()
        var face by mutableStateOf(Expression.Blink)
        try{
            bot.save(prior.copy(visible=true,animate=false,swipeGestures=true,touchTracking=true,sound=false,haptic=false))
            compose.mainClock.autoAdvance=false
            compose.setContent{
                AstraCodeTheme{
                    AstraBot(face,Modifier.size(96.dp).testTag("gesture-robot"),idle=true,
                        idleSequence=emptyList(),externalGaze=androidx.compose.ui.geometry.Offset(-1f,0f))
                }
            }
            compose.mainClock.advanceTimeBy(200)
            val node=compose.onNodeWithTag("gesture-robot")
            node.assert(SemanticsMatcher.expectValue(RobotGazeKey,"left"))
            node.performTouchInput{swipeRight(durationMillis=150)}
            compose.mainClock.advanceTimeBy(100)
            node.assert(SemanticsMatcher.expectValue(RobotVisualPoseKey,MascotPose.Wave.name))
            compose.runOnIdle{face=Expression.Building}
            compose.mainClock.advanceTimeBy(100)
            node.performTouchInput{swipeRight(durationMillis=150)}
            compose.mainClock.advanceTimeBy(100)
            node.assert(SemanticsMatcher.expectValue(RobotVisualPoseKey,mascotPoseFor(Expression.Building).name))
            // Actual Android platform effect identifiers; no bundled synthesized assets.
            assertNull(botPlatformSound(bot.read(),false))
            bot.save(bot.read().copy(sound=true))
            assertEquals(android.view.SoundEffectConstants.CLICK,botPlatformSound(bot.read(),false))
            assertEquals(android.view.SoundEffectConstants.NAVIGATION_DOWN,botPlatformSound(bot.read(),true))
            bot.save(bot.read().copy(visible=false))
            assertNull(botPlatformSound(BotExperienceStore(BotExperienceStore.preferences(context)).read(),true))
        }finally{compose.mainClock.autoAdvance=true;bot.save(prior)}
    }
}
