package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.ui.screens.EditorWelcomeScreen
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ProviderEvidenceUiTest{
    @get:Rule val compose=createComposeRule()
    private val custom=AiProvider.OPENAI_COMPATIBLE
    private val endpoint="https://provider-fixture.invalid/v1"
    private fun keyFixture()="fixture-api-key-"+"a".repeat(24)

    @Test fun pickerOpeningAndOfflineDiagnosticNeverAutoSend(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("provider-offline-picker-fixture",Context.MODE_PRIVATE)
        prefs.edit().clear().putString("base_url_custom",endpoint).commit()
        val assistant=WorkspaceAiAssistant(context)
        val workspace="provider-preset-ui-"+UUID.randomUUID()
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assistant.saveApiKey(custom,keyFixture(),endpoint)
            val reviewed=ChatRoute(custom,"fixture-model").withReviewedEndpoint(prefs)
            compose.setContent{AstraCodeTheme{
                ChatModels(reviewed,prefs,assistant,false,onSelect={},onDismiss={},workspaceId=workspace)
            }}
            compose.waitUntil(timeoutMillis=10_000){runCatching{compose.onNodeWithTag("provider-load-catalog").assertExists()}.isSuccess}
            compose.onNodeWithTag("provider-load-catalog").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("AstraOffline blocks provider catalog requests.").assertDoesNotExist()
            assertNull(assistant.cachedModelCatalog(custom,endpoint))
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
            compose.onNodeWithContentDescription("Inspect last-used model").performScrollTo().performClick()
            compose.onNodeWithTag("provider-health-review").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("AstraOffline is on. Network diagnostic blocked.").performScrollTo().assertIsDisplayed()
            assertNull(assistant.cachedProviderHealth(custom,"fixture-model",endpoint))
            compose.onNodeWithContentDescription("Close model evidence").performClick()
            compose.onNodeWithTag("provider-project-presets").performScrollTo().performClick()
            compose.onNodeWithTag("provider-preset-name").performScrollTo().performTextInput("Offline reviewer")
            compose.onNodeWithTag("provider-preset-save").performScrollTo().performClick()
            compose.waitUntil(timeoutMillis=10_000){runCatching{
                ProjectRecords(context,workspace).read("chat-model-presets-v1").isNotEmpty()
            }.getOrDefault(false)}
            val record=ProjectRecords(context,workspace).read("chat-model-presets-v1").values.single()
            assertEquals("Offline reviewer",ProjectModelPreset.decode(record).name)
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{runCatching{ProjectRecords(context,workspace).save("chat-model-presets-v1",emptyMap())};assistant.removeApiKey(custom);AstraOfflineNetwork.setOffline(context,false);prefs.edit().clear().commit()}
    }

    @Test fun visibleRecentProviderModelIsHiddenWhenAnotherCredentialBecomesItsExactId(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("provider-display-epoch-fixture",Context.MODE_PRIVATE)
        val model="another-fixture-key-"+"B".repeat(24)
        prefs.edit().clear().putString("base_url_custom",endpoint).putString("model_custom",model).commit()
        val assistant=WorkspaceAiAssistant(context)
        val shown=mutableStateOf(true)
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assistant.removeApiKey(AiProvider.OPENAI)
            assistant.saveApiKey(custom,keyFixture(),endpoint)
            assertTrue(assistant.providerModelIdIsSafe(custom,model,endpoint))
            val route=ChatRoute(custom,model).withReviewedEndpoint(prefs)
            compose.setContent{AstraCodeTheme{if(shown.value){
                ChatModels(route,prefs,assistant,false,onSelect={},onDismiss={},startProviders=true)
            }}}
            compose.waitUntil(10_000){compose.onAllNodesWithText(model,substring=false).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText(model,substring=false).performScrollTo().assertIsDisplayed()
            // No picker navigation/reopen is needed for the changed credential.
            assistant.saveApiKey(AiProvider.OPENAI,model)
            compose.waitUntil(10_000){compose.onAllNodesWithText(model,substring=false).fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithText(model,substring=false).assertDoesNotExist()
            assertFalse(assistant.providerModelIdIsSafe(custom,model,endpoint))
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{
            compose.runOnIdle{shown.value=false}
            compose.waitForIdle()
            assistant.removeApiKey(custom);assistant.removeApiKey(AiProvider.OPENAI)
            AstraOfflineNetwork.setOffline(context,false);prefs.edit().clear().commit()
        }
    }
    @Test fun passiveWelcomeAndSettingsLabelsHideRotatedCredentialWithoutChangingSavedRoute(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("passive-model-label-fixture",Context.MODE_PRIVATE)
        val model="passive-model-fixture-"+"Q".repeat(24)
        prefs.edit().clear().putString("base_url_custom",endpoint).commit()
        val assistant=WorkspaceAiAssistant(context)
        val shown=mutableStateOf(true)
        val settings=mutableStateOf(false)
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assistant.removeApiKey(AiProvider.OPENAI)
            assistant.saveApiKey(custom,keyFixture(),endpoint)
            val route=ChatRoute(custom,model).withReviewedEndpoint(prefs)
            route.persist(prefs,null)
            assertTrue(assistant.providerModelIdIsSafe(custom,model,endpoint))
            compose.setContent{AstraCodeTheme{if(shown.value){
                val label=rememberPassiveModelLabel(assistant,route,endpoint)
                if(settings.value){
                    StudioSettings("Fixture",{},false,{},route,"Fixture",{},{},{},{},
                        initialCategory="AI & Models",modelDisplayLabel=label)
                }else EditorWelcomeScreen(
                    modifier=Modifier.fillMaxSize(),displayName="Developer",model=label,
                    markPosition={},prompt="",onPrompt={},onContinue={},navigate={},projects=emptyList(),
                    onSelectProject={},onWorkspaces={},onNewProject={},onNewFile={},onOpenExternalFile={},
                    recent=emptyList(),onResume={},onAttach={}
                )
            }}}
            compose.waitUntil(10_000){runCatching{
                compose.onNodeWithTag("home-model").assertTextContains(model,substring=true)
            }.isSuccess}
            compose.onNodeWithTag("home-model").performScrollTo().assertIsDisplayed()
            compose.runOnIdle{settings.value=true}
            compose.waitUntil(10_000){compose.onAllNodesWithText(model,substring=false).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText(model,substring=false).assertIsDisplayed()

            // The model ID is now the exact locally stored credential of another
            // provider. Neither passive screen may continue showing it.
            assistant.saveApiKey(AiProvider.OPENAI,model)
            compose.waitUntil(10_000){compose.onAllNodesWithText("Review model ID",substring=false).fetchSemanticsNodes().isNotEmpty()&&
                compose.onAllNodesWithText(model,substring=false).fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithText("Review model ID",substring=false).assertIsDisplayed()
            compose.runOnIdle{settings.value=false}
            compose.waitUntil(10_000){runCatching{
                compose.onNodeWithTag("home-model").assertTextContains("Review model ID",substring=true)
            }.isSuccess}
            compose.onNodeWithTag("home-model").performScrollTo().assertIsDisplayed()
            compose.onAllNodesWithText(model,substring=false).assertCountEquals(0)
            assertEquals(route,ChatRoute.read(prefs))
            assertEquals(model,prefs.getString("model_custom",null))
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{
            compose.runOnIdle{shown.value=false}
            compose.waitForIdle()
            assistant.removeApiKey(custom);assistant.removeApiKey(AiProvider.OPENAI)
            AstraOfflineNetwork.setOffline(context,false);prefs.edit().clear().commit()
        }
    }

}
