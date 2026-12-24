package com.astracode.app

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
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
}
