package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ProviderEvidenceAndroidTest{
    private val custom=AiProvider.OPENAI_COMPATIBLE
    private val endpoint="https://provider-fixture.invalid/v1"
    private val other="https://other-provider-fixture.invalid/v1"
    private fun keyFixture()="fixture-api-key-"+"a".repeat(24)

    @Test fun oldCustomConversationRequiresExplicitBindingAndChangedEndpointStaysBlocked(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("provider-binding-test",Context.MODE_PRIVATE)
        prefs.edit().clear().putString("base_url_custom",endpoint)
            .putString("chat_route_legacy","custom").putString("chat_model_legacy","fixture-model").commit()
        val old=ChatRoute.read(prefs,"legacy")
        assertTrue(chatRouteEndpointReviewRequired(prefs,"legacy",old))
        old.persist(prefs,"legacy")
        assertTrue(chatRouteEndpointReviewRequired(prefs,"legacy",ChatRoute.read(prefs,"legacy")))
        val explicit=old.withReviewedEndpoint(prefs)
        explicit.persist(prefs,"legacy")
        val reviewed=ChatRoute.read(prefs,"legacy")
        assertFalse(chatRouteEndpointReviewRequired(prefs,"legacy",reviewed))
        val binding=prefs.getString("chat_reviewed_endpoint_legacy",null).orEmpty()
        assertTrue(binding.matches(Regex("[a-f0-9]{64}")));assertFalse(binding.contains("provider-fixture"))
        prefs.edit().putString("base_url_custom","https://PROVIDER-FIXTURE.invalid:443/v1/chat/completions").commit()
        assertFalse(chatRouteEndpointReviewRequired(prefs,"legacy",reviewed))
        prefs.edit().putString("base_url_custom",other).commit()
        assertTrue(chatRouteEndpointReviewRequired(prefs,"legacy",reviewed))
        reviewed.persist(prefs,"legacy")
        assertTrue(chatRouteEndpointReviewRequired(prefs,"legacy",ChatRoute.read(prefs,"legacy")))
        reviewed.persist(prefs,"fork")
        assertTrue(chatRouteEndpointReviewRequired(prefs,"fork",ChatRoute.read(prefs,"fork")))
        assertTrue(runCatching{reviewed.withReviewedEndpoint(prefs)}.isFailure)
        ChatRoute(custom,"fixture-model").withReviewedEndpoint(prefs).persist(prefs,"legacy")
        assertFalse(chatRouteEndpointReviewRequired(prefs,"legacy",ChatRoute.read(prefs,"legacy")))
        assertFalse(chatRouteEndpointReviewRequired(prefs,"none",ChatRoute(AiProvider.OPENAI,"fixed-model")))
        prefs.edit().clear().commit()
    }

    @Test fun customKeyBindingAndLegacyMigrationNeverContactChangedEndpoint(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val assistant=WorkspaceAiAssistant(context)
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assistant.removeApiKey(custom)
            // Simulate a credential from an earlier version with no endpoint metadata.
            ApiKeyVault(context,custom.id).save(keyFixture())
            assertTrue(assistant.hasApiKey(custom))
            assertFalse(assistant.hasApiKeyForEndpoint(custom,endpoint))
            assertTrue(assistant.canConfirmLegacyApiKeyEndpoint(custom,endpoint))
            val before=assistant.testConnection(custom,"fixture-model",endpoint)
            assertFalse(before.succeeded);assertEquals(AiProviderHealthOutcome.CONFIGURATION,before.observation?.outcome)
            assistant.confirmLegacyApiKeyEndpoint(custom,endpoint)
            assertTrue(assistant.hasApiKeyForEndpoint(custom,endpoint))
            assertFalse(assistant.hasApiKeyForEndpoint(custom,other))
            assertFalse(assistant.canConfirmLegacyApiKeyEndpoint(custom,other))
            val blocked=assistant.testConnection(custom,"fixture-model",endpoint)
            assertEquals(AiProviderHealthOutcome.OFFLINE,blocked.observation?.outcome)
            assertFalse(blocked.succeeded);assertEquals(0,AstraOfflineNetwork.activeExternalCount)
            assertEquals(AiProviderHealthOutcome.OFFLINE,WorkspaceAiAssistant(context).cachedProviderHealth(custom,"fixture-model",endpoint)?.outcome)
            val mismatch=assistant.testConnection(custom,"fixture-model",other)
            assertFalse(mismatch.succeeded);assertEquals(AiProviderHealthOutcome.CONFIGURATION,mismatch.observation?.outcome)
            assertNull(assistant.cachedProviderHealth(custom,"fixture-model",other));assertEquals(0,AstraOfflineNetwork.activeExternalCount)
            // A simple invalid key input does not invalidate the existing good binding.
            assertTrue(runCatching{assistant.saveApiKey(custom,"too-short",other)}.isFailure)
            assertTrue(assistant.hasApiKeyForEndpoint(custom,endpoint))
            assistant.saveApiKey(custom,keyFixture()+"b",other)
            assertFalse(assistant.hasApiKeyForEndpoint(custom,endpoint));assertTrue(assistant.hasApiKeyForEndpoint(custom,other))
            assertNull(assistant.cachedProviderHealth(custom,"fixture-model",other))
            // Simulated process interruption in rotation: no endpoint may retrieve the saved key.
            context.getSharedPreferences("astracode_provider_evidence_v2",Context.MODE_PRIVATE).edit()
                .putString("credential_endpoint_custom","pending").commit()
            assertFalse(assistant.hasApiKeyForEndpoint(custom,other))
            assertFalse(assistant.canConfirmLegacyApiKeyEndpoint(custom,other))
            assistant.saveApiKey(custom,keyFixture(),other)
            assertTrue(assistant.hasApiKeyForEndpoint(custom,other))
        }finally{assistant.removeApiKey(custom);AstraOfflineNetwork.setOffline(context,false)}
    }

    @Test fun projectPresetsDoNotCarryCredentialOrAutoBindEndpoint(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("provider-preset-test",Context.MODE_PRIVATE)
        prefs.edit().clear().putString("base_url_custom",endpoint).commit()
        val preset=ProjectModelPreset.create("Review model","Review",ChatRoute(custom,"fixture-model"),prefs)
        val json=preset.encode()
        assertFalse(json.contains("provider-fixture.invalid"));assertFalse(json.contains("api-key"))
        assertEquals(preset,ProjectModelPreset.decode(json))
        assertTrue(preset.matchesEndpoint(prefs))
        prefs.edit().putString("base_url_custom",other).commit()
        assertFalse(preset.matchesEndpoint(prefs))
        assertTrue(runCatching{ProjectModelPreset.create("sk-"+"A".repeat(24),"Review",ChatRoute(custom,"fixture-model"),prefs)}.isFailure)
        prefs.edit().clear().commit()
    }


    @Test fun stalePrimaryDevelopmentRouteStopsBeforeProviderDispatchEvenWithNewBoundKey()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("development-custom-route-regression",Context.MODE_PRIVATE)
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"route-guard-fixture")
        val id=UUID.randomUUID().toString()
        val assistant=WorkspaceAiAssistant(context)
        AstraOfflineNetwork.setOffline(context,true)
        try{
            prefs.edit().clear().putString("base_url_custom",endpoint).commit()
            val old=ChatRoute(custom,"fixture-model").withReviewedEndpoint(prefs)
            old.persist(prefs,null)
            assistant.saveApiKey(custom,keyFixture(),endpoint)
            FileManagementSystem(root).use{storage->
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true;lowPower=false}
                try{
                    assertEquals(endpoint,run.checkedPrimaryEndpoint())
                    prefs.edit().putString("base_url_custom",other).commit()
                    assistant.saveApiKey(custom,keyFixture()+"b",other)
                    assertTrue(assistant.hasApiKeyForEndpoint(custom,other))
                    val stopped=runCatching{run.ask("Private fixture goal; do not send this to the changed route.")}.exceptionOrNull()
                    assertTrue(stopped is IllegalStateException)
                    assertTrue(stopped?.message.orEmpty().contains("Custom development route changed"))
                    assertEquals(0,run.calls);assertEquals(0,AstraOfflineNetwork.activeExternalCount)
                    assertTrue(runCatching{run.checkedPrimaryEndpoint(old,other)}.isFailure)
                    // Explicitly selecting the new exact route permits only its scoped
                    // local routing check; offline networking still prevents any send.
                    ChatRoute(custom,"fixture-model").withReviewedEndpoint(prefs).persist(prefs,null)
                    assertEquals(other,run.checkedPrimaryEndpoint())
                    assertTrue(runCatching{run.ask("Offline fixture, no external request.")}.exceptionOrNull() is AstraOfflineException)
                    assertEquals(0,AstraOfflineNetwork.activeExternalCount)
                }finally{run.detach()}
            }
        }finally{assistant.removeApiKey(custom);prefs.edit().clear().commit();AstraOfflineNetwork.setOffline(context,false);root.toFile().deleteRecursively()}
    }

    @Test fun workerApprovalCannotBeReusedForChangedCustomEndpointOrMissingKey(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("worker-custom-route-regression",Context.MODE_PRIVATE)
        val assistant=WorkspaceAiAssistant(context)
        AstraOfflineNetwork.setOffline(context,true)
        try{
            prefs.edit().clear().putString("base_url_custom",endpoint).putString("worker_provider_0",custom.id)
                .putString("worker_role_0","Reviewer").putString("worker_model_0","fixture-model").commit()
            assistant.saveApiKey(custom,keyFixture(),endpoint)
            val approved=configuredWorkers(prefs).single()
            assertEquals(endpoint,requireWorkerDevelopmentRoute(prefs,approved,listOf(approved),assistant::hasApiKeyForEndpoint))
            // Equivalent normalized URL keeps the actual endpoint identity.
            prefs.edit().putString("base_url_custom","https://PROVIDER-FIXTURE.invalid:443/v1/chat/completions").commit()
            assertEquals(endpoint,requireWorkerDevelopmentRoute(prefs,approved,listOf(approved),assistant::hasApiKeyForEndpoint))
            prefs.edit().putString("base_url_custom",other).commit()
            assistant.saveApiKey(custom,keyFixture()+"b",other)
            val changed=configuredWorkers(prefs).single()
            assertTrue(runCatching{requireWorkerDevelopmentRoute(prefs,approved,listOf(approved),assistant::hasApiKeyForEndpoint)}.isFailure)
            assertTrue(runCatching{requireWorkerDevelopmentRoute(prefs,changed,listOf(approved),assistant::hasApiKeyForEndpoint)}.isFailure)
            assertEquals(other,requireWorkerDevelopmentRoute(prefs,changed,listOf(changed),assistant::hasApiKeyForEndpoint))
            assistant.removeApiKey(custom)
            val missing=runCatching{requireWorkerDevelopmentRoute(prefs,changed,listOf(changed),assistant::hasApiKeyForEndpoint)}.exceptionOrNull()
            assertTrue(missing?.message.orEmpty().contains("not confirmed"))
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
            val builtIn=AiWorker("Reviewer",AiProvider.OPENAI,"fixture-model","")
            assertEquals("",requireWorkerDevelopmentRoute(prefs,builtIn,emptyList()){_,_->error("Built-in routes remain unchanged")})
        }finally{assistant.removeApiKey(custom);prefs.edit().clear().commit();AstraOfflineNetwork.setOffline(context,false)}
    }

    @Test fun slashMissionCarriesOnlyTheAlreadyReviewedActiveThreadRoute(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("mission-thread-route-regression",Context.MODE_PRIVATE)
        try{
            prefs.edit().clear().putString("base_url_custom",endpoint).commit()
            val reviewed=ChatRoute(custom,"thread-a-model").withReviewedEndpoint(prefs)
            reviewed.persist(prefs,"threadA")
            val otherRoute=ChatRoute(AiProvider.OPENAI,"thread-b-model")
            otherRoute.persist(prefs,"threadB")
            assertEquals(otherRoute,ChatRoute.read(prefs))
            assertTrue(persistReviewedChatMissionRoute(prefs,"threadA",ChatRoute.read(prefs,"threadA")))
            assertEquals(reviewed,ChatRoute.read(prefs));assertEquals(reviewed,ChatRoute.read(prefs,"threadA"))
            assertEquals(otherRoute,ChatRoute.read(prefs,"threadB"))
            otherRoute.persist(prefs,"threadB")
            prefs.edit().putString("base_url_custom",other).commit()
            assertFalse(persistReviewedChatMissionRoute(prefs,"threadA",ChatRoute.read(prefs,"threadA")))
            assertEquals(otherRoute,ChatRoute.read(prefs))
            assertTrue(chatRouteEndpointReviewRequired(prefs,"threadA",ChatRoute.read(prefs,"threadA")))
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun teamReviewAndSavedRoomCannotSilentlySubstituteACustomEndpoint(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("team-normalized-route-regression",Context.MODE_PRIVATE)
        try{
            prefs.edit().clear().putString("base_url_custom",endpoint)
                .putString("worker_provider_0",custom.id).putString("worker_role_0","Reviewer").putString("worker_model_0","fixture-model")
                .putString("worker_provider_1",AiProvider.OPENAI.id).putString("worker_role_1","Developer").putString("worker_model_1","fixed-model").commit()
            val primary=ChatRoute(AiProvider.OPENAI,"fixed-model")
            val selected=teamChoices(prefs,primary).filter{it.route.cli==null}
            assertEquals(2,selected.size)
            val saved=SavedRoomTeam(selected.map(::roomAgentIdentity),false)
            assertEquals(selected,resolveReviewedTeamSelection(prefs,primary,selected,false))
            assertEquals(selected,saved.resolve(teamChoices(prefs,primary)))
            prefs.edit().putString("base_url_custom","https://PROVIDER-FIXTURE.invalid:443/v1/chat/completions").commit()
            val equivalent=requireNotNull(resolveReviewedTeamSelection(prefs,primary,selected,false))
            assertTrue(sameReviewedChatAgent(selected.first(),equivalent.first()))
            prefs.edit().putString("base_url_custom",other).commit()
            assertNull(resolveReviewedTeamSelection(prefs,primary,selected,false))
            assertNull(saved.resolve(teamChoices(prefs,primary)))
            prefs.edit().putString("base_url_custom","http://insecure.invalid/v1").commit()
            assertTrue(teamChoices(prefs,primary).none{it.route.provider==custom&&it.route.cli==null})
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun rotatedCredentialCannotReuseAReviewedCatalogDiagnosticOrCapabilityReceipt(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val assistant=WorkspaceAiAssistant(context)
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assistant.saveApiKey(custom,keyFixture(),endpoint)
            val reviewed=assistant.providerEvidenceRouteId(custom,endpoint)
            assertTrue(reviewed.matches(Regex("[a-f0-9]{64}")))
            assertEquals(reviewed,assistant.providerEvidenceRouteId(custom,"https://PROVIDER-FIXTURE.invalid:443/v1/chat/completions"))
            assistant.saveApiKey(custom,keyFixture()+"b",endpoint)
            val current=assistant.providerEvidenceRouteId(custom,endpoint)
            assertNotEquals(reviewed,current)
            val catalog=runCatching{assistant.fetchModelCatalog(custom,endpoint,true,expectedEvidenceRouteId=reviewed)}.exceptionOrNull()
            assertTrue(catalog is IllegalStateException);assertTrue(catalog?.message.orEmpty().contains("credential changed"))
            val diagnostic=assistant.testConnection(custom,"fixture-model",endpoint,reviewed)
            assertFalse(diagnostic.succeeded);assertNull(diagnostic.observation)
            assertTrue(diagnostic.message.contains("credential changed"))
            assertTrue(runCatching{assistant.saveUserCapabilityOverrides(custom,"fixture-model",1000L,true,true,endpoint,reviewed)}.isFailure)
            val unconfirmed=assistant.userCapabilityConfirmations(custom,"fixture-model",endpoint)
            assertFalse(unconfirmed.toolCallingConfirmed);assertFalse(unconfirmed.streamingConfirmed);assertNull(unconfirmed.contextWindowTokens)
            assistant.saveUserCapabilityOverrides(custom,"fixture-model",1000L,true,true,endpoint,current)
            assertTrue(assistant.userCapabilityConfirmations(custom,"fixture-model",endpoint).toolCallingConfirmed)
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{assistant.removeApiKey(custom);AstraOfflineNetwork.setOffline(context,false)}
    }

    @Test fun exactCredentialOrCustomEndpointEnteredAsProbeModelIsRefusedBeforeAnyEvidence(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val assistant=WorkspaceAiAssistant(context)
        val key=keyFixture()
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assistant.saveApiKey(custom,key,endpoint)
            assertTrue(safeProviderModelId(key))
            for(reflection in listOf(key,"echo-"+key,endpoint,"provider-fixture.invalid/model")){
                assertFalse(assistant.providerModelIdIsSafe(custom,reflection,endpoint))
                val result=assistant.testConnection(custom,reflection,endpoint)
                assertFalse(result.succeeded);assertNull(result.observation)
                assertFalse(result.message.contains(key));assertFalse(result.message.contains(endpoint))
                assertNull(assistant.cachedProviderHealth(custom,reflection,endpoint))
                assertTrue(runCatching{assistant.saveUserCapabilityOverrides(custom,reflection,1000L,true,true,endpoint)}.isFailure)
            }
            assertTrue(runCatching{assistant.saveApiKey(custom,key,endpoint+"/"+key)}.isFailure)
            assertTrue(assistant.hasApiKeyForEndpoint(custom,endpoint))
            assertTrue(assistant.providerModelIdIsSafe(custom,"ordinary-model",endpoint))
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{assistant.removeApiKey(custom);AstraOfflineNetwork.setOffline(context,false)}
    }

    @Test fun centralRequestsRejectSavedKeyInModelFieldEvenWhenItBelongsToAnotherProvider(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val assistant=WorkspaceAiAssistant(context)
        val key=keyFixture()
        val another="another-fixture-key-"+"B".repeat(24)
        val events=mutableListOf<AiStreamEvent>()
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assistant.saveApiKey(custom,key,endpoint)
            assistant.removeApiKey(AiProvider.OPENAI)
            assertTrue(assistant.providerModelIdIsSafe(custom,another,endpoint))
            assistant.saveApiKey(AiProvider.OPENAI,another)
            // A cached safe decision must expire when another provider saves that exact key.
            assertFalse(assistant.providerModelIdIsSafe(custom,another,endpoint))
            assertTrue(safeProviderModelId(key));assertTrue(safeProviderModelId(another))
            for(model in listOf(key,"namespace/"+key,another)){
                assertFalse(assistant.providerModelIdIsSafe(custom,model,endpoint))
                assertTrue(runCatching{assistant.sendChatMessage(custom,model,endpoint,"","Fixture only",onEvent={events+=it})}.exceptionOrNull() is IllegalArgumentException)
                assertTrue(runCatching{assistant.sendLiteralChatMessage(custom,model,endpoint,"Hi"){events+=it}}.exceptionOrNull() is IllegalArgumentException)
                assertTrue(runCatching{assistant.createWorkspaceProposal(custom,model,endpoint,"Fixture",emptyList(),onEvent={events+=it})}.exceptionOrNull() is IllegalArgumentException)
                assertTrue(runCatching{assistant.planAgentTasks(custom,model,endpoint,"Fixture",emptyList(),onEvent={events+=it})}.exceptionOrNull() is IllegalArgumentException)
                assertTrue(runCatching{assistant.getModelCapabilities(custom,model,endpoint)}.exceptionOrNull() is IllegalArgumentException)
                val diagnostic=assistant.testConnection(custom,model,endpoint)
                assertFalse(diagnostic.succeeded);assertNull(diagnostic.observation)
            }
            assertFalse(assistant.providerModelIdIsSafe(AiProvider.OPENAI,key))
            assertTrue(runCatching{assistant.sendChatMessage(AiProvider.OPENAI,key,"","","Fixture only",onEvent={events+=it})}.isFailure)
            assertTrue(assistant.providerModelIdIsSafe(custom,"ordinary-model",endpoint))
            assistant.removeApiKey(AiProvider.OPENAI)
            assertTrue(assistant.providerModelIdIsSafe(custom,another,endpoint))
            assertTrue(events.isEmpty());assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{
            assistant.removeApiKey(custom);assistant.removeApiKey(AiProvider.OPENAI);AstraOfflineNetwork.setOffline(context,false)
        }
    }

    @Test fun displayEpochTracksActualPrivateCredentialChangesAcrossAssistants(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val assistant=WorkspaceAiAssistant(context)
        val second=WorkspaceAiAssistant(context)
        val observed=mutableListOf<ProviderCredentialDisplayEpoch>()
        val subscription=second.observeModelSafetyDisplayEpoch{observed+=it}
        val before=assistant.modelSafetyDisplayEpoch()
        try{
            assistant.saveApiKey(custom,keyFixture(),endpoint)
            val saved=assistant.modelSafetyDisplayEpoch()
            assertEquals(before.sequence+2,saved.sequence)
            assertFalse(saved.changing)
            assertEquals(saved,second.modelSafetyDisplayEpoch())
            assertEquals(ProviderCredentialDisplayEpoch(before.sequence+1,true),observed[1])
            assertFalse(second.providerModelIdIsSafe(custom,keyFixture(),endpoint))
            assistant.removeApiKey(custom)
            assertEquals(ProviderCredentialDisplayEpoch(saved.sequence+2,false),second.modelSafetyDisplayEpoch())
            assertTrue(observed[observed.lastIndex-1].changing)
        }finally{subscription.close();assistant.removeApiKey(custom)}
    }
}
