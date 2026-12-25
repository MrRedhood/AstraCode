package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiProvider
import com.astracode.connectors.WorkspaceAiAssistant
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ModelPickerNavigationUiTest{
    @get:Rule val compose=createComposeRule()

    @Test fun nestedConnectionCancelReturnsToExistingManualModelDraft(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("model-picker-nested-cancel",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val assistant=WorkspaceAiAssistant(context)
        var visible by mutableStateOf(true)
        var selected:ChatRoute?=null
        try{
            compose.setContent{
                AstraCodeTheme{
                    if(visible)ChatModels(ChatRoute(AiProvider.OPENAI,""),prefs,assistant,false,
                        onSelect={selected=it},onDismiss={visible=false})
                }
            }
            compose.onNodeWithTag("ai-manual-model-toggle").performScrollTo().performClick()
            compose.onNodeWithTag("ai-manual-model-input").performScrollTo().performTextReplacement("fixture-local-model")
            compose.onNodeWithTag("model-picker-connection").performScrollTo().performClick()
            compose.onNodeWithText("Provider connection").assertIsDisplayed()
            compose.onNodeWithTag("model-picker-cancel-connection").assertIsDisplayed().assertIsEnabled().performClick()
            compose.onNodeWithText("AI model").assertIsDisplayed()
            compose.onNodeWithTag("ai-manual-model-input").performScrollTo()
                .assertTextContains("fixture-local-model")
            compose.runOnIdle{
                assertTrue(visible)
                assertNull(selected)
            }
        }finally{
            compose.runOnIdle{visible=false}
            compose.waitForIdle()
            prefs.edit().clear().commit()
        }
    }

    @Test fun directConnectionCancelClosesOnlyTheConnectionEntryPoint(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("model-picker-direct-cancel",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val assistant=WorkspaceAiAssistant(context)
        var visible by mutableStateOf(true)
        var selected:ChatRoute?=null
        try{
            compose.setContent{
                AstraCodeTheme{
                    if(visible)ChatModels(ChatRoute(AiProvider.OPENAI,""),prefs,assistant,true,
                        onSelect={selected=it},onDismiss={visible=false})
                }
            }
            compose.onNodeWithText("Provider connection").assertIsDisplayed()
            compose.onNodeWithTag("model-picker-cancel-connection").assertIsDisplayed().assertIsEnabled().performClick()
            compose.onNodeWithText("Provider connection").assertDoesNotExist()
            compose.runOnIdle{
                assertFalse(visible)
                assertNull(selected)
            }
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun changedEntryRequestUpdatesTheVisibleDialogWithoutDependingOnDisposal(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("model-picker-entry-update",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val assistant=WorkspaceAiAssistant(context)
        var connection by mutableStateOf(false)
        var providers by mutableStateOf(false)
        try{
            compose.setContent{
                AstraCodeTheme{
                    ChatModels(ChatRoute(AiProvider.OPENAI,""),prefs,assistant,connection,
                        onSelect={},onDismiss={},startProviders=providers)
                }
            }
            compose.onNodeWithTag("model-picker-models-screen").assertIsDisplayed()
            compose.runOnIdle{connection=true}
            compose.onNodeWithTag("model-picker-connection-screen").assertIsDisplayed()
            compose.onNodeWithTag("connect-key").assertExists()
            compose.runOnIdle{connection=false;providers=true}
            compose.onNodeWithTag("model-picker-providers-screen").assertIsDisplayed()
            compose.onNodeWithText("Providers").assertIsDisplayed()
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun activityShowsOnlyTheActualOperationAndCatalogCancel(){
        var work by mutableStateOf<ModelPickerOperation?>(ModelPickerOperation.CHECK_ROUTE)
        var cancelled=0
        compose.setContent{
            AstraCodeTheme{
                CompositionLocalProvider(LocalAstraMotionAllowed provides false){
                    work?.let{ModelPickerActivity(it){cancelled++}}
                }
            }
        }
        compose.onNodeWithText(ModelPickerOperation.CHECK_ROUTE.title).assertIsDisplayed()
        compose.onNodeWithTag("model-picker-cancel-catalog").assertDoesNotExist()
        compose.onNodeWithTag("model-picker-activity-motion").assertDoesNotExist()
        compose.runOnIdle{work=ModelPickerOperation.SAVE_CONNECTION}
        compose.onNodeWithText(ModelPickerOperation.SAVE_CONNECTION.title).assertIsDisplayed()
        compose.onNodeWithTag("model-picker-cancel-catalog").assertDoesNotExist()
        compose.runOnIdle{work=ModelPickerOperation.CATALOG}
        compose.onNodeWithText(ModelPickerOperation.CATALOG.title).assertIsDisplayed()
        compose.onNodeWithTag("model-picker-cancel-catalog").performClick()
        compose.runOnIdle{
            assertEquals(1,cancelled)
            work=null
        }
        compose.onNodeWithTag("model-picker-activity").assertDoesNotExist()
        compose.onNodeWithTag("model-picker-cancel-catalog").assertDoesNotExist()
    }
}
