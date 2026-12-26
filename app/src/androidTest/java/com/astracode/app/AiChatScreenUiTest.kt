package com.astracode.app

import android.content.Context
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import com.astracode.buildengine.BuildDiagnostic
import com.astracode.buildengine.BuildDiagnosticSeverity
import com.astracode.connectors.AiRecovery
import com.astracode.connectors.ActivityRecorder
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiChangeOperation
import com.astracode.connectors.AI_UPLOAD_BYTES
import com.astracode.filesystem.FileManagementSystem
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.MessageActivity
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.WorkspaceAiAssistant
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class AiChatScreenUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun premiumChatRouteControlsRemainIndependentAtLargeText() {
        var selected=""
        composeRule.setContent {
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,1.6f)){
                AstraCodeTheme {
                    Box(Modifier.width(280.dp)){
                        ChatBar(provider="OpenAI",model="Example coding model",enabled=true,notices=false,
                            history={selected="history"},search={},inbox={},connection={},settings={},browser={},close={},
                            providers={selected="provider"},models={selected="model"},newChat={selected="new"})
                    }
                }
            }
        }
        val model=composeRule.onNodeWithTag("chat-active-model").assertIsDisplayed().assertHasClickAction()
        val provider=composeRule.onNodeWithTag("chat-active-provider").assertIsDisplayed().assertHasClickAction()
        listOf(model,provider).forEach { control->
            val bounds=control.getUnclippedBoundsInRoot()
            assertTrue(bounds.bottom-bounds.top>=48.dp&&bounds.right-bounds.left>=180.dp)
        }
        model.assertTextContains("Example coding model",substring=true).performClick()
        composeRule.runOnIdle{assertEquals("model",selected)}
        provider.assertTextContains("OpenAI",substring=true).performClick()
        composeRule.runOnIdle{assertEquals("provider",selected)}
        composeRule.onNodeWithContentDescription("History").assertIsDisplayed().performClick()
        composeRule.runOnIdle{assertEquals("history",selected)}
        composeRule.onNodeWithContentDescription("New chat").assertIsDisplayed().performClick()
        composeRule.runOnIdle{assertEquals("new",selected)}
    }

    @Test
    fun regularWidthChatHeaderKeepsModelAndProviderOnOneIndependentRow(){
        var selected=""
        composeRule.setContent {
            // Force a representative regular logical width while staying inside
            // the physical emulator window on both Android suites.
            val physical=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(physical*.65f,1f)){
                AstraCodeTheme {
                    Box(Modifier.width(450.dp)){
                        ChatBar(provider="OpenAI",model="Coding model",enabled=true,notices=false,
                            history={selected="history"},search={},inbox={},connection={},settings={},browser={},close={},
                            providers={selected="provider"},models={selected="model"},newChat={selected="new"})
                    }
                }
            }
        }
        val model=composeRule.onNodeWithTag("chat-active-model").assertIsDisplayed().assertHasClickAction()
        val provider=composeRule.onNodeWithTag("chat-active-provider").assertIsDisplayed().assertHasClickAction()
        val m=model.getUnclippedBoundsInRoot();val p=provider.getUnclippedBoundsInRoot()
        assertTrue(m.right<=p.left+1.dp && m.top<p.bottom && p.top<m.bottom)
        assertTrue(m.bottom-m.top>=48.dp&&p.bottom-p.top>=48.dp&&m.right-m.left>=48.dp&&p.right-p.left>=48.dp)
        val bar=composeRule.onNodeWithTag("chat-route-bar").getUnclippedBoundsInRoot()
        assertTrue("Regular-width route controls do not need two stacked rows",bar.bottom-bar.top<100.dp)
        model.performTouchInput{click()}
        composeRule.runOnIdle{assertEquals("model",selected)}
        provider.performTouchInput{click()}
        composeRule.runOnIdle{assertEquals("provider",selected)}
    }

    @Test
    fun veryNarrowLargeFontComposerKeepsPermissionAndActionsTouchTargets(){
        var selected=""
        composeRule.setContent{
            val physical=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(physical,2f)){
                AstraCodeTheme {
                    Box(Modifier.width(240.dp)){
                        ChatComposer(onMission=null,planning=false,togglePlan={selected="plan"},value="Draft",
                            enabled=true,onValueChange={},onAttach={selected="attach"},hasFiles=false,
                            onActions={selected="tools"},permissionLabel="Full Access",onPermissions={selected="permission"},
                            scopeLabel="Prompt only",onContextScope={selected="context"},onFindMessages={selected="find"},
                            onPromptRecipes={selected="recipes"},toolsEnabled=true,onVoice={selected="voice"},
                            onTerminal=null,onAgents={selected="agents"},onSend={selected="send"},onStop={},sending=false)
                    }
                }
            }
        }
        val context=composeRule.onNodeWithTag("chat-draft-scope").assertIsDisplayed().assertHasClickAction()
        val permission=composeRule.onNodeWithTag("chat-composer-permissions").assertIsDisplayed().assertHasClickAction()
        val actions=composeRule.onNodeWithTag("chat-composer-menu").assertIsDisplayed().assertHasClickAction()
        val c=context.getUnclippedBoundsInRoot();val p=permission.getUnclippedBoundsInRoot();val a=actions.getUnclippedBoundsInRoot()
        listOf(c,p,a).forEach{bounds->assertTrue(bounds.right-bounds.left>=48.dp&&bounds.bottom-bounds.top>=48.dp)}
        assertTrue("Large text at 240dp keeps permission and context separate, Actions in a new row",
            c.right<=p.left+1.dp&&a.top>=maxOf(c.bottom,p.bottom)-1.dp)
        permission.assertTextContains("Full Access",substring=true).performTouchInput{click()}
        composeRule.runOnIdle{assertEquals("permission",selected)}
        context.performTouchInput{click()}
        composeRule.runOnIdle{assertEquals("context",selected)}
        composeRule.onAllNodesWithText("Plan").assertCountEquals(0)
        composeRule.onAllNodesWithText("Tools").assertCountEquals(0)
        actions.performTouchInput{click()}
        composeRule.onAllNodesWithText("Plan").assertCountEquals(1)
        composeRule.onAllNodesWithText("Tools").assertCountEquals(1)
        composeRule.onNodeWithText("Plan").assertIsDisplayed().performTouchInput{click()}
        composeRule.runOnIdle{assertEquals("plan",selected)}
        actions.performTouchInput{click()}
        composeRule.onNodeWithText("Tools").assertIsDisplayed().performTouchInput{click()}
        composeRule.runOnIdle{assertEquals("tools",selected)}
    }

    @Test
    fun premiumProviderCardsShowActualLocalKeyStateAndSelectExactRoute() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("premium-provider-cards",Context.MODE_PRIVATE)
        val api=com.astracode.connectors.AiProvider.OPENAI
        val other=com.astracode.connectors.AiProvider.CEREBRAS
        var chosen:com.astracode.connectors.AiProvider?=null
        composeRule.setContent {
            AstraCodeTheme {
                Column(Modifier.width(280.dp).fillMaxHeight()){
                    ProviderPicker(prefs,api,null,setOf(api),onBack={}){
                        provider,local->assertNull(local);chosen=provider
                    }
                }
            }
        }
        val search=composeRule.onNodeWithTag("provider-search")
        search.performTextReplacement(api.displayName)
        composeRule.onNodeWithTag("provider-option-"+api.id).assertIsDisplayed().assertIsSelected()
            .assertTextContains("Saved key",substring=true)
        composeRule.runOnIdle{assertNull(chosen)}
        search.performTextReplacement(other.displayName)
        composeRule.onNodeWithTag("provider-option-"+other.id).assertIsDisplayed().assertIsNotSelected()
            .assertTextContains("API key needed",substring=true).performClick()
        composeRule.runOnIdle{assertEquals(other,chosen)}
    }

    @Test
    fun premiumModelCardSeparatesSelectionEvidenceAndFavoriteActions(){
        var action=""
        composeRule.setContent{
            AstraCodeTheme{
                Box(Modifier.width(240.dp)){
                    ModelCatalogCard("Example model","16k context · Streaming",true,true,
                        onPick={action="pick"},onInspect={action="inspect"},favorite=false,onFavorite={action="favorite"})
                }
            }
        }
        val card=composeRule.onNodeWithText("Example model").assertIsDisplayed().assertIsSelected().assertHasClickAction()
        card.performClick()
        composeRule.runOnIdle{assertEquals("pick",action)}
        composeRule.onNodeWithContentDescription("Inspect model evidence").assertIsDisplayed().performClick()
        composeRule.runOnIdle{assertEquals("inspect",action)}
        composeRule.onNodeWithContentDescription("Favorite model").assertIsDisplayed().performClick()
        composeRule.runOnIdle{assertEquals("favorite",action)}
    }

    @Test
    fun chatScreenShowsComposerModelPickerAndConversationDrawer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("ai_chat_ui_test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val assistant = WorkspaceAiAssistant(context)
        val store = AiConversationStore(context)

        try {
            composeRule.setContent {
                AstraCodeTheme {
                    AiChatScreen(
                        activeWorkspaceId = "ui-test-workspace",
                        assistant = assistant,
                        conversationStore = store,
                        preferences = preferences,
                    )
                }
            }

            composeRule.onNodeWithText("What’s on your mind?").assertIsDisplayed()
            composeRule.onAllNodesWithText("Prompts").assertCountEquals(0)
            composeRule.onNodeWithTag("chat-actions").performClick()
            composeRule.onNodeWithText("AI actions").assertIsDisplayed()
            composeRule.onNodeWithText("Chat controls").assertIsDisplayed()
            val review=composeRule.onNodeWithText("Review permissions").assertIsDisplayed().assertHasClickAction()
            val reviewBounds=review.getUnclippedBoundsInRoot()
            assertTrue(reviewBounds.bottom-reviewBounds.top>=48.dp&&reviewBounds.right-reviewBounds.left>=130.dp)
            composeRule.onNodeWithText("Inspect chat context").assertIsDisplayed().performClick()
            composeRule.onNodeWithText("Send a message in this chat to inspect its context.").assertIsDisplayed()
            composeRule.onNodeWithText("Close").performClick()
            composeRule.onNodeWithTag("chat-actions").assertExists()
            composeRule.onNodeWithTag("chat-actions").performClick()
            composeRule.onNodeWithText("Choose tools").performClick()
            composeRule.onNodeWithText("Web search").assertExists()
            composeRule.onNodeWithText("Save").performClick()
            composeRule.onNodeWithContentDescription("Chat menu").performClick()
            composeRule.onNodeWithText("AI settings").assertIsDisplayed()
            composeRule.onNodeWithText("Close AI chat").assertIsDisplayed()
            composeRule.onNodeWithText("Provider connection").performClick()
            composeRule.onNodeWithText("Cancel").performClick()
            fun clickMode(label:String){
                val action=composeRule.onNodeWithText(label)
                if(runCatching{action.assertIsDisplayed()}.isFailure){
                    // Narrow or font-scaled composers expose these same modes in
                    // the fixed Actions menu rather than a clipped scrolling strip.
                    composeRule.onNodeWithTag("chat-composer-menu").assertIsDisplayed().performClick()
                }
                action.assertIsDisplayed().performClick()
            }
            clickMode("Plan")
            composeRule.onNodeWithText("Plan mode · Read only").assertIsDisplayed()
            assertTrue(preferences.getBoolean("chat-plan-ui-test-workspace",false))
            clickMode("Plan ✓")
            composeRule.onNodeWithText("Moderate").performClick()
            composeRule.onNodeWithTag("access-CUSTOM").performClick()
            composeRule.onNodeWithTag("grant-WRITE").performScrollTo().performClick()
            composeRule.onNodeWithText("Save").performClick()
            assertTrue(ChatPermissions.read(preferences, "ui-test-workspace").automatic(Grant.WRITE))
            clickMode("Tools")
            composeRule.onNodeWithText("Web search").assertExists()
            composeRule.onNodeWithText("Turn off all").performScrollTo().performClick()
            composeRule.onNodeWithText("Save").performClick()
            assertTrue(preferences.getStringSet("chat-tools-ui-test-workspace", null)?.isEmpty() == true)
            composeRule.onNodeWithText("Ask AstraCode anything…").assertExists()

            composeRule.onNodeWithTag("chat-active-model").performClick()
            composeRule.onNodeWithText("AI model").assertIsDisplayed()
            composeRule.onNodeWithTag("ai-provider-openai").assertIsDisplayed()
            composeRule.onNodeWithTag("ai-manual-model-toggle").performClick()
            composeRule.onNodeWithText("Model ID").assertExists()
            composeRule.onNodeWithTag("ai-manual-model-toggle").performClick()
            composeRule.onNodeWithTag("ai-provider-openai").performClick()
            for (provider in listOf("qwen", "deepseek")) {
                composeRule.onNodeWithTag("provider-option-web-$provider").assertDoesNotExist()
                composeRule.onNodeWithTag("provider-option-$provider-local").assertDoesNotExist()
                composeRule.onNodeWithTag("provider-option-$provider").assertExists()
            }
            composeRule.onNodeWithContentDescription("Back to models").performClick()
            composeRule.onNodeWithContentDescription("Close model selector").assertExists()
            composeRule.onNodeWithContentDescription("Close model selector").performClick()

            composeRule.onNodeWithContentDescription("History").performClick()
            composeRule.onNodeWithText("Conversations").assertIsDisplayed()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("No conversations yet.")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("No conversations yet.").assertIsDisplayed()
        } finally {
            store.close()
        }
    }

    @Test
    fun selectingOneModelDisablesSavedRoomAndReopeningDoesNotRestoreTeam() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace=java.util.UUID.randomUUID().toString()
        val prefs=context.getSharedPreferences("room-model-switch-$workspace",Context.MODE_PRIVATE)
        val assistant=WorkspaceAiAssistant(context)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Saved team")
        val route=ChatRoute(com.astracode.connectors.AiProvider.OPENAI,"fixture-primary")
        val visible=androidx.compose.runtime.mutableStateOf(true)
        val memory=ChatRoomTeamMemory(context,workspace)
        try {
            store.appendMessage(thread.id,AiConversationRole.USER,"Saved room history fixture")
            route.persist(prefs,thread.id)
            prefs.edit().putString("active_ai_thread_"+workspace,thread.id)
                .putString("worker_provider_0","groq").putString("worker_role_0","Review")
                .putString("worker_model_0","fixture-review")
                .putString("worker_provider_1","groq").putString("worker_role_1","Test")
                .putString("worker_model_1","fixture-test").commit()
            val team=configuredWorkers(prefs).map{ChatAgent(it.role,ChatRoute(it.provider,it.model),it.baseUrl)}
            assertEquals(2,team.size)
            val initial=memory.beginSelection(prefs,thread.id)
            assertTrue(memory.finishSelection(prefs,initial,team,true))
            composeRule.setContent {
                AstraCodeTheme {
                    if(visible.value)AiChatScreen(activeWorkspaceId=workspace,assistant=assistant,
                        conversationStore=store,preferences=prefs)
                }
            }
            composeRule.waitUntil(10_000){
                composeRule.onAllNodesWithText("2 agents").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Saved room history fixture").assertExists()
            composeRule.onNodeWithTag("chat-active-model").performClick()
            composeRule.onNodeWithTag("ai-manual-model-toggle").performClick()
            composeRule.onNodeWithTag("ai-manual-model-input").performTextReplacement("fixture-solo")
            composeRule.onNodeWithText("Use").performClick()
            composeRule.waitUntil(10_000) {
                !prefs.getBoolean(roomTeamEnabledKey(thread.id),true)&&memory.read(thread.id)==null&&
                    composeRule.onAllNodesWithText("fixture-solo").fetchSemanticsNodes().isNotEmpty()&&
                    composeRule.onAllNodesWithTag("chat-room-saving").fetchSemanticsNodes().isEmpty()
            }
            composeRule.onNodeWithTag("chat-active-model").assertIsEnabled()
            composeRule.onAllNodesWithText("2 agents").assertCountEquals(0)
            composeRule.runOnIdle{visible.value=false}
            composeRule.waitForIdle()
            composeRule.runOnIdle{visible.value=true}
            composeRule.waitUntil(10_000){
                composeRule.onAllNodesWithText("fixture-solo").fetchSemanticsNodes().isNotEmpty()&&
                    composeRule.onAllNodesWithText("Saved room history fixture").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onAllNodesWithText("2 agents").assertCountEquals(0)
            assertFalse(prefs.getBoolean(roomTeamEnabledKey(thread.id),true))
            assertNull(memory.read(thread.id))
        } finally {
            composeRule.runOnIdle{visible.value=false}
            composeRule.waitForIdle()
            memory.remove(thread.id)
            store.deleteThread(thread.id)
            store.close()
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun offlineDesignerAppliesAndUndoesActualChatMenuVisibility() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("design-chat-ui-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val store = AiConversationStore(context)
        val assistant = WorkspaceAiAssistant(context)
        val workspace = "design-chat-ui"
        val designs = AstraDesignStore(preferences, workspace)
        try {
            composeRule.setContent {
                AstraCodeTheme {
                    AiChatScreen(activeWorkspaceId = workspace, preferences = preferences, designer = designs,
                        assistant = assistant, conversationStore = store)
                }
            }
            fun openDesigner() {
                composeRule.onNodeWithTag("chat-actions").performClick()
                composeRule.onNodeWithText("UI Designer").performScrollTo().performClick()
                composeRule.onNodeWithTag("design-screen-Explorer").performScrollTo().performClick()
                composeRule.onNodeWithTag("design-drag-new_file").assertExists()
                composeRule.onNodeWithTag("design-screen-Chat").performScrollTo().performClick()
                composeRule.onNodeWithTag("design-drag-activity").assertExists()
            }
            openDesigner()
            composeRule.onNodeWithTag("design-local-request").performScrollTo().performTextInput("hide Browser")
            composeRule.onNodeWithText("Preview request").performScrollTo().performClick()
            composeRule.onNodeWithText("Apply to screen").performClick()
            composeRule.onNodeWithTag("astra-designer-close").performClick()
            composeRule.onNodeWithContentDescription("Chat menu").performClick()
            composeRule.onNodeWithTag("design-chat-action-browser").assertDoesNotExist()
            composeRule.onNodeWithTag("design-chat-action-settings").assertExists()
            composeRule.onNodeWithTag("design-chat-action-search").performClick()
            composeRule.onNodeWithTag("chat-lookup-close").performClick()
            openDesigner()
            composeRule.onNodeWithTag("astra-designer-undo").assertIsDisplayed().assertIsEnabled().performClick()
            composeRule.onNodeWithTag("astra-designer-status").assertExists()
            composeRule.runOnIdle {
                assertEquals(ScreenDesign(DesignScreen.Chat), designs[DesignScreen.Chat])
                assertEquals(ScreenDesign(DesignScreen.Chat), AstraDesignStore(preferences, workspace)[DesignScreen.Chat])
                assertTrue(!designs.canUndo(DesignScreen.Chat))
            }
            composeRule.onNodeWithTag("astra-designer-close").performClick()
            composeRule.onNodeWithContentDescription("Chat menu").performClick()
            composeRule.onNodeWithTag("design-chat-action-browser").assertExists()
        } finally {
            store.close()
        }
    }

    @Test
    fun offlineDesignerAddsRealOptInChatShortcutWithoutProvider(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val preferences=context.getSharedPreferences("design-native-shortcut-ui",Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val store=AiConversationStore(context);val assistant=WorkspaceAiAssistant(context)
        val workspace="design-native-"+java.util.UUID.randomUUID()
        val designs=AstraDesignStore(preferences,workspace)
        val clicked=java.util.concurrent.atomic.AtomicReference<String?>(null)
        try{
            composeRule.setContent{
                AstraCodeTheme{AiChatScreen(activeWorkspaceId=workspace,preferences=preferences,designer=designs,
                    assistant=assistant,conversationStore=store,onDesignShortcut={clicked.set(it)})}
            }
            composeRule.onNodeWithTag("chat-actions").performClick()
            composeRule.onNodeWithText("UI Designer").performScrollTo().performClick()
            composeRule.onNodeWithTag("design-screen-Chat").performScrollTo().performClick()
            composeRule.onNodeWithTag("design-local-request").performScrollTo().performTextInput("add Project terminal to chat")
            composeRule.onNodeWithText("Preview request").performScrollTo().performClick()
            composeRule.runOnIdle{
                assertTrue("project_terminal" !in designs[DesignScreen.Chat].visibleOrder)
                assertTrue("project_terminal" in requireNotNull(designs.draft(DesignScreen.Chat)).visibleOrder)
                assertNull(clicked.get())
            }
            composeRule.onNodeWithText("Apply to screen").performClick()
            composeRule.onNodeWithTag("astra-designer-close").performClick()
            composeRule.onNodeWithContentDescription("Chat menu").performClick()
            composeRule.onNodeWithTag("design-chat-action-project_terminal").performScrollTo().performClick()
            composeRule.runOnIdle{
                assertEquals("project_terminal",clicked.get())
                assertTrue("project_terminal" in AstraDesignStore(preferences,workspace)[DesignScreen.Chat].visibleOrder)
            }
        }finally{store.close()}
    }

    @Test
    fun branchesFromOneMessageWithoutCopyingLaterTurns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("chat-fork-ui", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = AiConversationStore(context)
        val workspace = "branch-ui-" + java.util.UUID.randomUUID()
        val assistant = WorkspaceAiAssistant(context)
        try {
            val source = store.createThread(workspace, "Original")
            store.appendMessage(source.id, AiConversationRole.USER, "Start here")
            store.appendMessage(source.id, AiConversationRole.ASSISTANT, "Branch at this answer")
            store.appendMessage(source.id, AiConversationRole.USER, "Do not copy this later turn")
            prefs.edit().putString("active_ai_thread_" + workspace, source.id).commit()
            composeRule.setContent {
                AstraCodeTheme {
                    AiChatScreen(activeWorkspaceId = workspace, assistant = assistant,
                        conversationStore = store, preferences = prefs)
                }
            }
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Branch at this answer").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithContentDescription("Message options").performClick()
            composeRule.onNodeWithText("Branch from here").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("From parent conversation").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Do not copy this later turn").assertDoesNotExist()
            assertTrue(store.loadMessages(source.id).any { it.content == "Do not copy this later turn" })
            composeRule.onNodeWithContentDescription("Message options").performClick()
            composeRule.onNodeWithText("Save as project task").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty()
            }
            val savedTask=store.loadWorkspaceTasks(workspace).single()
            assertEquals("Branch at this answer",savedTask.body)
            assertFalse(savedTask.completed)
            composeRule.onNodeWithText("Done").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Reopen").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Draft").performClick()
            assertTrue(store.loadWorkspaceTasks(workspace).single().completed)
        } finally {
            store.loadWorkspaceTasks(workspace).forEach { store.deleteWorkspaceTask(workspace, it.id) }
            store.listThreads(workspace).forEach { store.deleteThread(it.id) }
            store.close()
        }
    }

    @Test
    fun retiredWebRoutesRestoreMatchingApiWithoutOpeningWebChat() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("ui-retired-web-routes", Context.MODE_PRIVATE)
        val store = AiConversationStore(context)
        val assistant = WorkspaceAiAssistant(context)
        try {
            for (provider in listOf("qwen", "deepseek")) {
                for (alias in listOf("web-$provider", "$provider-local")) {
                    prefs.edit().clear()
                        .putString("chat_route",alias)
                        .putString("model_$alias","obsolete-web-model")
                        .putString("model_$provider","saved-api-model")
                        .putString("chat_route_previous",alias)
                        .putString("chat_model_previous","old-web-model").commit()
                    assertEquals(provider,ChatRoute.read(prefs).provider.id)
                    assertEquals("saved-api-model",ChatRoute.read(prefs).model)
                    assertEquals(provider,ChatRoute.read(prefs,"previous").id)
                    assertEquals("saved-api-model",ChatRoute.read(prefs,"previous").model)
                }
            }
            prefs.edit().clear().putString("chat_route","web-qwen").commit()
            assertEquals("",ChatRoute.read(prefs).model)
            composeRule.setContent {
                AstraCodeTheme {
                    AiChatScreen("retired-web-route-test", assistant = assistant, conversationStore = store, preferences = prefs)
                }
            }
            composeRule.onNodeWithTag("ai-chat-composer").assertExists()
            composeRule.onNodeWithTag("open-web-qwen").assertDoesNotExist()
            composeRule.onNodeWithTag("open-web-deepseek").assertDoesNotExist()
            composeRule.onNodeWithTag("manual-web-bridge").assertDoesNotExist()
            composeRule.onNodeWithTag("chat-actions").performClick()
            composeRule.onNodeWithText("Manual Qwen / DeepSeek local tools").assertDoesNotExist()
        } finally {
            store.close()
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun chatRestoresChangesAndClearsDraftsOnRequest() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "draft-" + java.util.UUID.randomUUID()
        val prefs = context.getSharedPreferences("ai_chat_recovery_test", Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("save_drafts_" + workspace, true).commit()
        val store = AiConversationStore(context)
        val recovery = AiRecovery(store)
        val assistant = WorkspaceAiAssistant(context)
        try {
            recovery.saveDraft(workspace, null, "restore this")
            composeRule.setContent {
                AstraCodeTheme {
                    AiChatScreen(activeWorkspaceId = workspace, assistant = assistant, conversationStore = store,
                        preferences = prefs)
                }
            }
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText("restore this").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("ai-chat-composer").performTextReplacement("updated draft")
            composeRule.waitUntil(10_000) { recovery.draft(workspace, null) == "updated draft" }
            composeRule.onNodeWithContentDescription("History").performClick()
            composeRule.onNodeWithTag("chat-draft-recovery").assertIsDisplayed().performClick()
            composeRule.waitUntil(10_000) { recovery.draft(workspace, null) == null }
            assertEquals(false, prefs.getBoolean("save_drafts_" + workspace, true))
        } finally {
            prefs.edit().clear().commit()
            recovery.clearDrafts(workspace)
            store.close()
        }
    }

    @Test
    fun slashCommandsRunLocallyAndOpenProviderModelPopups() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("ai_chat_slash_test", Context.MODE_PRIVATE)
        preferences.edit().clear().putString("chat_route","openai").putString("model_openai","fixture-model").commit()
        val assistant = WorkspaceAiAssistant(context)
        val store = AiConversationStore(context)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val drafts = ChatDrafts()
        val localOnly = object: ChatReplySource {
            override fun configured(provider: com.astracode.connectors.AiProvider) = true
            override fun send(provider: com.astracode.connectors.AiProvider, model: String, baseUrl: String,
                history: String, prompt: String, media: List<com.astracode.connectors.ChatMedia>,
                cacheScope: String?, literalOnly: Boolean, onEvent: (AiStreamEvent) -> Unit): String {
                calls.incrementAndGet()
                error("Local commands must not send a provider request")
            }
        }

        try {
            composeRule.setContent {
                AstraCodeTheme {
                    AiChatScreen(
                        activeWorkspaceId = "slash-test-workspace",
                        assistant = assistant,
                        conversationStore = store,
                        preferences = preferences,
                        replySource = localOnly,
                        draftStore = drafts,
                    )
                }
            }

            composeRule.onNodeWithTag("ai-chat-composer").performClick().performTextInput("/help")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            val help = "Commands: /help, /new, /models, /provider, /history, /settings, /explain, /review, /fix, /tests"
            // Keyboard dismissal/inset animation is platform-driven, not Compose-idle.
            // Require the actual visible notice after the typed command is consumed.
            composeRule.waitUntil(5_000) {
                runCatching { composeRule.onNodeWithText(help).assertIsDisplayed() }.isSuccess
            }
            composeRule.onNodeWithText(help).assertIsDisplayed()
            composeRule.onNodeWithTag("ai-chat-composer").assert(
                androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    androidx.compose.ui.semantics.SemanticsProperties.EditableText, androidx.compose.ui.text.AnnotatedString("")))

            // A navigation command with a pasted multiline request is not
            // consent to discard that request. It must remain editable.
            val pastedDraft = "/new\nKeep this exact request."
            val localError = "Use /new alone, without extra text or attachments. Your draft was kept."
            composeRule.onNodeWithTag("ai-chat-composer").performClick().performTextReplacement(pastedDraft)
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.waitUntil(5_000) {
                runCatching { composeRule.onNodeWithText(localError).assertIsDisplayed() }.isSuccess
            }
            composeRule.onNodeWithTag("ai-chat-composer").assert(
                androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    androidx.compose.ui.semantics.SemanticsProperties.EditableText, androidx.compose.ui.text.AnnotatedString(pastedDraft)))
            assertEquals(0,calls.get())
            assertTrue(store.listThreads("slash-test-workspace").isEmpty())

            // Local navigation should never request upload consent for files
            // it cannot send, or move them to an unintended conversation.
            val attachment = ChatFile(android.net.Uri.parse("content://test/slash.txt"),"slash.txt","text/plain",12L)
            composeRule.runOnIdle { drafts.attachments[null] = listOf(attachment) }
            composeRule.onNodeWithTag("ai-chat-composer").performClick().performTextReplacement("/help")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            val attachmentError = "Use /help alone, without extra text or attachments. Your draft was kept."
            composeRule.waitUntil(5_000) {
                runCatching { composeRule.onNodeWithText(attachmentError).assertIsDisplayed() }.isSuccess
            }
            composeRule.runOnIdle {
                assertEquals(null,drafts.current)
                assertEquals("/help",drafts.text.value)
                assertEquals(listOf(attachment),drafts.attachments[null])
                drafts.attachments.remove(null)
            }
            assertEquals(0,calls.get())

            composeRule.onNodeWithTag("ai-chat-composer").performClick().performTextReplacement("/models")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.onNodeWithTag("model-picker-models-screen").assertIsDisplayed()
            composeRule.onNodeWithText("AI model").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Close model selector").performClick()
            // Type only after the previous dialog's real surface has gone away.
            composeRule.waitUntil(5_000){
                composeRule.onAllNodesWithTag("model-picker-models-screen").fetchSemanticsNodes().isEmpty()
            }

            composeRule.onNodeWithTag("ai-chat-composer").performClick().performTextInput("/provider")
            composeRule.onNodeWithTag("ai-chat-composer").assertTextContains("/provider")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.waitUntil(5_000){
                composeRule.onAllNodesWithTag("model-picker-connection-screen").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("model-picker-connection-screen").assertIsDisplayed()
            composeRule.onNodeWithText("Provider connection").assertIsDisplayed()
            // A real password-field tap opens the IME; the pinned footer must remain
            // visible and independently touchable without scrolling the credential form.
            val keyField=composeRule.onNodeWithTag("connect-key").performScrollTo().assertIsDisplayed()
            keyField.performTouchInput { click() }
            keyField.assertIsFocused()
            keyField.performTextInput("synthetic-fixture-not-a-real-key")
            val saveConnection=composeRule.onNodeWithTag("model-picker-save-connection")
            val cancelConnection=composeRule.onNodeWithTag("model-picker-cancel-connection")
            composeRule.waitUntil(5_000){
                runCatching{saveConnection.assertIsDisplayed().assertIsEnabled();cancelConnection.assertIsDisplayed().assertIsEnabled()}.isSuccess
            }
            listOf(saveConnection,cancelConnection).forEach{action->
                val bounds=action.getUnclippedBoundsInRoot()
                assertTrue(bounds.bottom-bounds.top>=48.dp&&bounds.right-bounds.left>=48.dp)
            }
            // Cancel deliberately: this regression never persists a credential or calls a provider.
            cancelConnection.performTouchInput { click() }
            composeRule.waitUntil(5_000){
                composeRule.onAllNodesWithTag("model-picker-connection-screen").fetchSemanticsNodes().isEmpty()
            }

            composeRule.onNodeWithTag("ai-chat-composer").performClick().performTextInput("/new")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithText("Started a new conversation.").assertIsDisplayed()
                }.isSuccess
            }
            composeRule.onNodeWithText("Started a new conversation.").assertIsDisplayed()
            assertEquals(0, calls.get())
            assertTrue(store.listThreads("slash-test-workspace").isEmpty())
        } finally {
            preferences.edit().clear().commit()
            store.close()
        }
    }

    @Test
    fun aiSlashCommandsDispatchMultilineCodeThroughNormalProviderFlow() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="multiline-slash-"+java.util.UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture-model").commit()
        val store=AiConversationStore(context)
        val code="val total = 1\nprintln(total)"
        val expanded=checkNotNull(expandChatSlashCommand("/fix $code"))
        assertEquals(expanded,expandChatSlashCommand("/FIX\n$code"))
        assertEquals(expanded,expandChatSlashCommand("/fix\t$code"))
        assertNull(expandChatSlashCommand("/fix\n  "))
        val prompts=java.util.concurrent.CopyOnWriteArrayList<String>()
        val source=object:ChatReplySource {
            override fun configured(provider:com.astracode.connectors.AiProvider)=true
            override fun send(provider:com.astracode.connectors.AiProvider,model:String,baseUrl:String,history:String,
                prompt:String,media:List<com.astracode.connectors.ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                check(!literalOnly)
                prompts+=prompt
                val answer="Multiline request received."
                onEvent(AiStreamEvent.TextDelta(answer));return answer
            }
        }
        try{
            composeRule.setContent{AstraCodeTheme{AiChatScreen(workspace,
                assistant=WorkspaceAiAssistant(context),conversationStore=store,preferences=prefs,replySource=source)}}
            composeRule.onNodeWithTag("ai-chat-composer").performClick().performTextReplacement("/FIX\n$code")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.waitUntil(10_000){store.listThreads(workspace).firstOrNull()?.let{
                store.loadMessages(it.id).any{message->message.role==AiConversationRole.ASSISTANT&&message.content=="Multiline request received."}
            }==true}
            assertEquals(1,prompts.size)
            assertTrue(prompts.single().contains(expanded))
            val messages=store.loadMessages(store.listThreads(workspace).single().id)
            assertEquals(expanded,messages.single{it.role==AiConversationRole.USER}.content)
        }finally{store.listThreads(workspace).forEach{store.deleteThread(it.id)};store.close();prefs.edit().clear().commit()}
    }

    @Test
    fun modelSwitchIsExplicitAndKeepsDraft() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("chat_switch_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = AiConversationStore(context)
        val assistant = WorkspaceAiAssistant(context)
        try {
            composeRule.setContent {
                AstraCodeTheme {
                    AiChatScreen("switch-test", assistant = assistant, conversationStore = store,
                        preferences = prefs)
                }
            }
            composeRule.onNodeWithTag("ai-chat-composer").performTextInput("unsent")
            composeRule.onNodeWithTag("chat-active-model").performClick()
            composeRule.onNodeWithTag("ai-provider-openai").performClick()
            composeRule.onNodeWithTag("provider-option-groq").performScrollTo().performClick()
            composeRule.onNodeWithContentDescription("Close model selector").performClick()
            assertEquals(null, prefs.getString("provider", null))
            composeRule.onNodeWithTag("chat-active-model").performClick()
            composeRule.onNodeWithTag("ai-provider-openai").performClick()
            composeRule.onNodeWithTag("provider-option-groq").performScrollTo().performClick()
            composeRule.onNodeWithTag("ai-manual-model-toggle").performClick()
            composeRule.onNodeWithTag("ai-manual-model-input").performTextInput("custom-test")
            composeRule.onNodeWithText("Use").performClick()
            composeRule.onNodeWithText("unsent").assertExists()
            composeRule.onNodeWithText("Groq").assertExists()
            composeRule.onNodeWithText("custom-test").assertExists()
            assertEquals("groq", prefs.getString("provider", null))
            assertEquals("custom-test", prefs.getString("model_groq", null))
        } finally { store.close() }
    }

    @Test
    fun searchFindsApiModelsAndCliCommandsWithoutChangingChat() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("provider_picker_test", Context.MODE_PRIVATE)
        prefs.edit().clear().putString("model_nvidia", "example/last-used-model").commit()
        val assistant = WorkspaceAiAssistant(context)
        var selection: ChatRoute? = null
        composeRule.setContent {
            AstraCodeTheme {
                ChatModels(ChatRoute(com.astracode.connectors.AiProvider.OPENAI, "original"), prefs,
                    assistant, false, { selection = it }, {})
            }
        }
        composeRule.onNodeWithTag("ai-provider-openai").performClick()
        val field = composeRule.onNodeWithTag("provider-search")
        field.performTextReplacement("agy")
        composeRule.onNodeWithTag("provider-option-ANTIGRAVITY").assertIsDisplayed()
        field.performTextReplacement("CEREBRAS")
        composeRule.onNodeWithTag("provider-option-cerebras").assertIsDisplayed()
        field.performTextReplacement("last-used-model")
        composeRule.onNodeWithTag("provider-option-nvidia").performClick()
        composeRule.runOnIdle { assertEquals(null, selection) }
        composeRule.onNodeWithText("example/last-used-model").performClick()
        composeRule.runOnIdle {
            assertEquals("nvidia", selection?.id)
            assertEquals("example/last-used-model", selection?.model)
        }
    }

    @Test
    fun buildProblemsPrioritizeErrorsAndOpenTheSelectedSource() {
        val issues = (1..4).map {
            BuildDiagnostic("src/Main.kt", it, 2,
                if (it == 4) BuildDiagnosticSeverity.ERROR else BuildDiagnosticSeverity.WARNING,
                "Problem " + it, "log")
        }
        var selected: BuildDiagnostic? = null
        composeRule.setContent { AstraCodeTheme {
            androidx.compose.foundation.layout.Column { BuildProblems(issues) { selected = it } }
        } }
        composeRule.onNodeWithText("Problem 4").assertIsDisplayed()
        composeRule.onAllNodesWithText("Problem 3").assertCountEquals(0)
        composeRule.onNodeWithText("View all").performClick()
        composeRule.onNodeWithTag("build-problems-results").performScrollToNode(hasTestTag("build-filtered-problem-src/Main.kt:3:2"))
        composeRule.onNodeWithTag("build-filtered-problem-src/Main.kt:3:2").assertHasClickAction().performClick()
        composeRule.runOnIdle { assertEquals(issues[2], selected) }
    }

    @Test
    fun nestedMarkdownKeepsCodeLiteralAndSeparatesBlocks() {
        val blocks = responseBlocks("## Summary\n\n1. **Bold and *italic***\n2. ~old~\n\n~~~bash\necho '**literal**'\n~~~")
        assertEquals(3, blocks.size)
        assertEquals("Summary", blocks[0].text.text)
        assertTrue(blocks[0].text.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(blocks[1].text.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
        assertTrue(blocks[1].text.text.startsWith("1.  Bold and italic"))
        assertEquals("bash", blocks.last().language)
        assertEquals("echo '**literal**'", blocks.last().text.text)
        assertTrue(responseBlocks("| A | B |\n|---|---|\n| c | d |").single().table)
    }

    @Test
    fun savedTimelineDistinguishesWritesAndOnlyAcceptsExplicitSummaries() {
        val recorder = ActivityRecorder()
        recorder.accept(AiStreamEvent.Status("internal"))
        recorder.accept(AiStreamEvent.Status("Public summary",publicSummary = true))
        recorder.accept(AiStreamEvent.ToolFinished("read_workspace_file",true,"notes.txt",7L))
        val store = AiConversationStore(ApplicationProvider.getApplicationContext<Context>())
        val id = store.createThread("ui-activity").id
        try {
            val reply = store.appendMessage(id,AiConversationRole.ASSISTANT,"Ready",
                activity = recorder.snapshot() + MessageActivity(ActivityKind.PROPOSED,"draft.txt"))
            assertEquals(3, reply.activity.size)
            store.addActivity(id,reply.id,listOf(MessageActivity(ActivityKind.CREATED,"draft.txt")),applied = true)
            val events = store.loadMessages(id).single().activity
            assertEquals(listOf(ActivityKind.SUMMARY, ActivityKind.READ, ActivityKind.CREATED), events.map { it.kind })
            assertTrue(!store.buildHistoryContext(id).contains("Public summary"))
            composeRule.setContent { AstraCodeTheme { WorkTimeline(events) } }
            composeRule.onNodeWithText("7 ms").assertExists()
            composeRule.onNodeWithTag("work-timeline").performClick()
            composeRule.onAllNodesWithText("7 ms").assertCountEquals(0)
        } finally {
            store.deleteThread(id)
            store.close()
        }
    }

    @Test
    fun fencedShellCodeNeedsAnExplicitReviewTap() {
        var received: String? = null
        composeRule.setContent {
            AstraCodeTheme { MessageBody("~~~bash\npwd\n~~~") { received = it } }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Review command").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(null, received)
        composeRule.onNodeWithText("Review command").performClick()
        composeRule.runOnIdle { assertEquals("pwd",received) }
    }

    @Test
    fun replacingRenderedMessageNeverKeepsStaleCommandReview() {
        val body=androidx.compose.runtime.mutableStateOf("~~~bash\npwd\n~~~")
        val received=mutableListOf<String>()
        composeRule.setContent {
            AstraCodeTheme { MessageBody(body.value) { received += it } }
        }
        composeRule.onNodeWithText("Review command").performClick()
        composeRule.runOnIdle { assertEquals(listOf("pwd"),received); body.value="Plain replacement" }
        composeRule.onNodeWithText("Plain replacement").assertExists()
        composeRule.onAllNodesWithText("Review command").assertCountEquals(0)
        composeRule.runOnIdle { body.value="~~~bash\necho next\n~~~" }
        composeRule.onNodeWithText("Review command").performClick()
        composeRule.runOnIdle { assertEquals(listOf("pwd","echo next"),received) }
    }

    @Test
    fun restoredResponseDisplaysActivityAndRichText() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("chat_render_test",Context.MODE_PRIVATE)
        val workspace = "sample-ui"
        val store = AiConversationStore(context)
        val assistant = WorkspaceAiAssistant(context)
        val thread = store.createThread(workspace, "Sample conversation")
        try {
            prefs.edit().clear().putString("active_ai_thread_" + workspace,thread.id).commit()
            var opened = ""
            store.appendMessage(thread.id,AiConversationRole.USER,"Add a dark theme to the project.")
            store.appendMessage(thread.id,AiConversationRole.ASSISTANT,
                "## Theme updated\n\nThe **dark theme** now follows the *system setting*.\n\n- Updated \u0060style.css\u0060\n- Kept the existing layout\n\n```css\nbody { color: #ffffff; }\n```",
                providerId = "openai",modelId = "GPT-4o",durationMillis = 42000L,
                usage = com.astracode.connectors.AiTokenUsage(inputTokens = 218,outputTokens = 94),activity = listOf(
                    MessageActivity(ActivityKind.SUMMARY,"Check the page and update the theme while preserving the layout."),
                    MessageActivity(ActivityKind.READ,"index.html",5L),
                    MessageActivity(ActivityKind.EDITED,"style.css"),
                    MessageActivity(ActivityKind.CREATED,"src/theme.kt"),
                ))
            composeRule.setContent {
                AstraCodeTheme {
                    AiChatScreen(workspace,assistant = assistant,conversationStore = store,
                        preferences = prefs,
                        access = ChatAccess(null,"project",{ "" },{},openFile = { opened = it }))
                }
            }
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText("Theme updated").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("work-timeline").assertExists()
            composeRule.onNodeWithText("Modified").assertExists()
            composeRule.onNodeWithText("Activity notes").assertExists()
            composeRule.onNodeWithText("Input 218  ·  Output 94 tokens").assertExists()
            composeRule.onNodeWithTag("chat-tool-action-0").performSemanticsAction(SemanticsActions.OnClick)
            composeRule.onNodeWithTag("chat-tool-detail-0").assertExists()
            composeRule.onNodeWithText("Duration · 5 ms").assertExists()
            composeRule.onNodeWithText("Open recorded file").performSemanticsAction(SemanticsActions.OnClick)
            composeRule.runOnIdle { assertEquals("index.html", opened) }
            composeRule.onNodeWithTag("chat-tool-action-0").performSemanticsAction(SemanticsActions.OnClick)

            composeRule.onNodeWithTag("chat-changes").performScrollTo().assertIsDisplayed().performClick()
            composeRule.waitUntil(5_000){composeRule.onAllNodesWithTag("chat-changed-file-1").fetchSemanticsNodes().isNotEmpty()}
            composeRule.onNodeWithTag("chat-changed-file-1").performScrollTo().assertIsDisplayed().assertTextContains("src/theme.kt")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.runOnIdle { assertEquals("src/theme.kt", opened) }
            composeRule.onNodeWithTag("chat-changes").performSemanticsAction(SemanticsActions.OnClick)
            composeRule.onNodeWithContentDescription("Expand code").performScrollTo().performClick()
            composeRule.onNodeWithContentDescription("Close code").performClick()
            if (InstrumentationRegistry.getArguments().getString("captureSample") == "true") {
                // Only the fixture's Compose root, never the device or any user conversation.
                val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
                java.io.File(context.getExternalFilesDir(null),"sample-chat.png").outputStream().use {
                    check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
                }
            }
        } finally {
            store.deleteThread(thread.id)
            store.close()
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun textOnlyToolCallsNeedApprovalAndFeedResultsBack() {
        kotlinx.coroutines.runBlocking {
            val call = """ASTRA_TOOL {"name":"TERMINAL","input":"pwd"}"""
            assertEquals(null,ToolCall.parse("Example " + call))
            assertEquals(null,ToolCall.parse(call + call))
            assertEquals(null,ToolCall.parse(call.replace("TERMINAL","UNKNOWN")))
            assertEquals("abZ",replaceUnique("abc","c","Z"))
            assertTrue(runCatching { replaceUnique("aaa","aa","Z") }.isFailure)
            var ran = 0
            val access = ChatAccess(null,"project",{ ran++; "Exit 0\n/project" },{})
            val enabled = setOf(ChatTool.TERMINAL)
            val actions = mutableListOf<MessageActivity>()
            toolTurn("check folder", enabled,"Test",access,{ _,_,_ -> false },{ actions += it }) { call }
            toolTurn("check folder", emptySet(),"Test",access,{ _,_,_ -> true },{ actions += it }) { call }
            assertEquals(0,ran)
            val reply = toolTurn("check folder",enabled,"Test",access,{ _,_,_ -> true },{ actions += it }) {
                if ("project" in it) "Folder found" else call
            }
            assertEquals("Folder found",reply)
            assertEquals(1,ran)
            assertEquals(ActivityKind.COMMAND,actions.single().kind)
            assertTrue(!publicAddress(java.net.InetAddress.getByName("127.0.0.1")))
            assertTrue(!publicAddress(java.net.InetAddress.getByName("192.168.1.2")))
        }
    }

    @Test
    fun approvedAgentCanRecoverAndVerifyUsingRealBash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = java.io.File(context.cacheDir, "agent-check").apply { mkdirs() }
        val runner = TermuxShell.get(context).runner(dir)
        val commands = listOf("exit 7", "printf 'ok' > message", "test -s message", "cat message")
        val approved = mutableListOf<String>()
        val steps = mutableListOf<MessageActivity>()
        val access = ChatAccess(null,dir.path,{ call ->
            val result = runner.execute(call.input)
            "Exit " + result.exitCode + "\n" + result.standardOutput
        },{})
        val answer = kotlinx.coroutines.runBlocking {
            toolTurn("verify result", setOf(ChatTool.TERMINAL), "Test",access,
                { _,_,_ -> error("No second approval for output") }, { steps += it },
                command = { line,_ -> approved += line; true }) { prompt ->
                if (steps.size == 1) assertTrue("Exit 7" in prompt)
                if (steps.size == commands.size) {
                    assertTrue("Exit 0\\nok" in prompt)
                    "Verified"
                } else {
                    "```json\nASTRA_TOOL " + org.json.JSONObject().put("name","TERMINAL")
                        .put("input",commands[steps.size]).toString() + "\n```"
                }
            }
        }
        assertEquals("Verified",answer)
        assertEquals(commands,approved)
        assertEquals(4,steps.size)
        assertTrue(steps.first().detail.contains("Exit 7"))
        java.io.File(dir,"message").delete()
    }

    @Test
    fun developerJdkCompilesAndRuns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (context.applicationInfo.targetSdkVersion != 28) return
        val runtime = TermuxShell.get(context)
        assertTrue(runtime.developer)
        val dir = java.io.File(context.cacheDir,"dev-check").apply { mkdirs() }
        java.io.File(dir,"Hello.java").writeText("""public class Hello { public static void main(String[] a) { System.out.println("Hello from AstraCode"); } }""")
        val runner = runtime.runner(dir)
        // Exercise exactly the reviewed, two-phase native acquisition/installation controller
        // used by the main Toolchains screen, not the separate terminal pkg shortcut.
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val spec=ToolTransferSpec.apt(listOf("openjdk-17","make"))
        instrumentation.runOnMainSync {
            assertTrue("Managed tool transfer did not start",ToolTransfers.start(context,spec))
            val owner=requireNotNull(ToolTransfers.state).operationId
            ToolTransfers.pause("stale-transferred-card")
            ToolTransfers.cancel("stale-transferred-card")
            assertEquals(owner,ToolTransfers.state?.operationId)
            assertTrue(ToolTransfers.state?.active==true)
        }
        val deadline=android.os.SystemClock.elapsedRealtime()+25*60_000L
        var finished:ToolTransferState?=null
        var phases=emptyList<ToolTransferPhase>()
        while(android.os.SystemClock.elapsedRealtime()<deadline){
            instrumentation.runOnMainSync {
                val current=ToolTransfers.state
                if(current?.spec==spec&&!current.active)finished=current
                phases=ToolTransfers.journal.filter{it.target==spec.id}.map{it.phase}
            }
            if(finished!=null)break
            Thread.sleep(250)
        }
        assertEquals("Managed install: "+finished?.message,ToolTransferPhase.COMPLETE,finished?.phase)
        assertTrue("No observed acquisition/install receipts: "+phases,
            phases.containsAll(listOf(ToolTransferPhase.DOWNLOADING,ToolTransferPhase.INSTALLING,ToolTransferPhase.COMPLETE)))
        // Read the actual installed dpkg database without network or package
        // scripts, independently of the installer's success receipt.
        val localInspection=runner.execute(aptToolInspectionScript(spec.packages),timeoutMillis=30_000)
        val packageState=requireNotNull(parseAptInstallationInspection(spec.packages,localInspection)){
            localInspection.standardError+localInspection.standardOutput
        }
        assertFalse(packageState.pending)
        assertEquals(spec.packages.toSet(),packageState.installed)
        val run = runner.execute("make --version && javac Hello.java && java -cp . Hello",timeoutMillis=90000)
        assertTrue(run.standardError + run.standardOutput, run.succeeded && run.standardOutput.contains("Hello from AstraCode"))
        // The ordinary Build & Run profile must resolve and execute the same installed
        // compiler. Use an isolated local wrapper fixture to exercise its actual process
        // environment and argv without pretending this Java program is an Android APK.
        val packageRoot=java.io.File("/data/data/com.astracode/tx/usr")
        val selectedHome=java.io.File(packageRoot,"lib/jvm/java-17-openjdk")
        val tools=resolveManualLocalGradleTools(context.filesDir,runtime.home,packageRoot,
            mapOf("jdk" to selectedHome.absolutePath),
            com.astracode.buildengine.BuildRuntimeArchitecture.from(System.getProperty("os.arch")))
        val chosen=requireNotNull(tools.jdk)
        assertEquals(selectedHome.canonicalFile,chosen.home)
        java.io.File(dir,"gradlew").writeText("set -e\njavac Hello.java\njava -cp . Hello\n")
        val command=manualGradleCommand(java.io.File("/system/bin/sh"),listOf("assembleDebug"),tools)
        val profile=com.astracode.buildengine.BuildExecutionProfile("Installed JDK fixture",
            com.astracode.buildengine.BuildTaskKind.BUILD,dir,dir,command,tools.environment,chosen.home,timeoutMillis=90000)
        val manual=com.astracode.buildengine.BuildProcessRunner().run(profile)
        assertTrue(manual.failureMessage.orEmpty()+"\n"+manual.output,
            manual.succeeded&&manual.output.contains("Hello from AstraCode"))
        // APT-installed commands live in the direct prefix/JDK bin, not the APK
        // catalog. Verify the retained dependency checker and alternate PTY shell
        // against the actual installed compiler; no additional packages needed.
        assertEquals(TerminalToolSource.DIRECT,terminalToolSource(runtime,"javac"))
        assertTrue(terminalToolAvailable(runtime,"make"))
        val shellDir=java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(),"direct-sh").toFile()
        val terminal=EmbeddedTerminal(context,shellDir)
        terminal.proStore.saveProfile(TerminalShellProfile.SH)
        composeRule.setContent{AstraCodeTheme{TerminalPane(terminal,shellDir.path)}}
        try{
            composeRule.onNodeWithTag("start-pty").performClick()
            composeRule.onNodeWithTag("active-terminal-shell-profile").assertTextContains("POSIX sh")
            composeRule.runOnIdle{
                assertTrue(terminal.failure.orEmpty(),(terminal.session?.pid?:0)>0)
                terminal.session!!.write("test -t 0 && test \"\${SHELL##*/}\" = sh && command -v javac >/dev/null && javac -version >/dev/null 2>&1 && printf ok > native-shell-result\r")
            }
            val proof=java.io.File(shellDir,"native-shell-result")
            composeRule.waitUntil(8000){proof.length()>0}
            assertEquals("ok",proof.readText())
        }finally{
            composeRule.runOnIdle{terminal.close()}
            shellDir.deleteRecursively()
        }
    }

    @Test
    fun packagedToolsWorkInCommandRunner() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val folder = java.io.File(context.cacheDir,"tool-test").apply { mkdirs() }
        val runtime = TermuxShell.get(context)
        val probe = ProcessBuilder(runtime.bash,"--version").directory(folder).redirectErrorStream(true)
            .apply { environment().putAll(runtime.environment(folder)) }.start()
        val banner = probe.inputStream.bufferedReader().use { it.readText() }
        assertTrue("Bash probe failed: " + banner, probe.waitFor() == 0 && banner.contains("GNU bash"))
        val runner = runtime.runner(folder)
        val result = runner.execute("set -e; bash --version; pkg list-all; pkg install grep; grep --version; printf abc | grep abc")
        assertTrue("Bash: " + result.standardError + result.standardOutput, result.succeeded)
        assertTrue(result.standardOutput.contains("GNU bash"))
        assertTrue(result.standardOutput.contains("GNU grep"))
        assertTrue(result.standardOutput.trim().endsWith("abc"))
        val tools = runner.execute("set -e; pkg uninstall grep; test ! -e \"\$PREFIX/bin/grep\"; pkg install grep; grep --version; curl --version; nano --version; awk --version; sed --version; tar --version; xz --version; coreutils --version")
        assertTrue(tools.standardError + tools.standardOutput, tools.succeeded)
        assertTrue(!runner.execute("pkg install no-such-tool").succeeded)
    }

    @Test
    fun interactiveShellRunsInProcessWithoutTermuxApp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val folder = java.io.File(context.cacheDir, "pty-test").apply { mkdirs() }
        val terminal = EmbeddedTerminal(context, folder)
        terminal.proStore.saveProfile(TerminalShellProfile.BASH)
        composeRule.setContent {
            AstraCodeTheme { TerminalPane(terminal, folder.path) }
        }
        try {
            composeRule.onNodeWithTag("start-pty").performClick()
            composeRule.runOnIdle {
                assertTrue(terminal.failure ?: "No shell process, pid " + terminal.session?.pid, (terminal.session?.pid ?: 0) > 0)
            }
            composeRule.runOnIdle { terminal.session!!.write("test -t 0 && test -n \"\$BASH_VERSION\" && pkg list-installed | grep -qx bash && echo ok > pty-result\r") }
            composeRule.waitUntil(8000) { java.io.File(folder,"pty-result").length() > 0 }
            assertEquals("ok",java.io.File(folder,"pty-result").readText().trim())
            composeRule.onNodeWithTag("active-terminal-shell-profile").assertTextContains("Bash")
            composeRule.runOnIdle{terminal.close()}
            val runtime=TermuxShell.get(context)
            val unavailable=listOf(TerminalShellProfile.ZSH,TerminalShellProfile.FISH).firstOrNull{runtime.profileExecutable(it)==null}
            if(unavailable!=null){
                composeRule.runOnIdle{terminal.proStore.saveProfile(unavailable)}
                composeRule.onNodeWithTag("start-pty").performClick()
                composeRule.onNodeWithTag("terminal-start-error").assertIsDisplayed()
                composeRule.runOnIdle{assertNull(terminal.session)}
            }
            composeRule.runOnIdle{terminal.proStore.saveProfile(TerminalShellProfile.SH)}
            composeRule.onNodeWithTag("start-pty").performClick()
            composeRule.onNodeWithTag("active-terminal-shell-profile").assertTextContains("POSIX sh")
            composeRule.runOnIdle{
                terminal.session!!.write("test -t 0 && test \"\${SHELL##*/}\" = sh && printf ok > sh-result\r")
            }
            composeRule.waitUntil(8000){java.io.File(folder,"sh-result").length()>0}
            assertEquals("ok",java.io.File(folder,"sh-result").readText())
        } finally {
            composeRule.runOnIdle { terminal.close();terminal.proStore.saveProfile(TerminalShellProfile.BASH) }
            java.io.File(folder,"pty-result").delete()
            java.io.File(folder,"sh-result").delete()
        }
    }

    @Test
    fun permissionsAreScopedAndRevocable() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("command-test",0)
        prefs.edit().clear().commit()
        val custom = ChatPermissions(AccessLevel.CUSTOM, setOf(Grant.WRITE))
        custom.save(prefs, "w")
        assertEquals(custom, ChatPermissions.read(prefs, "w"))
        assertTrue(!ChatPermissions.read(prefs, "other").automatic(Grant.WRITE))
        assertTrue(custom.canApply(listOf(AiChangeOperation.CREATE, AiChangeOperation.MODIFY)))
        assertTrue(!custom.canApply(listOf(AiChangeOperation.CREATE, AiChangeOperation.DELETE)))
        assertTrue(!custom.automatic(Grant.COMMAND))
        ChatPermissions(AccessLevel.FULL).save(prefs, "w")
        assertTrue(ChatTool.entries.all { ChatPermissions.read(prefs, "w").automatic(it.grant) })
        ChatPermissions().save(prefs,"w")
        assertTrue(Grant.entries.none { ChatPermissions.read(prefs, "w").automatic(it) })
    }

    @Test
    fun workspaceToolsCreateMoveEditAndRecoverWithoutSharingPrompts() {
        val root = java.nio.file.Files.createTempDirectory(ApplicationProvider.getApplicationContext<Context>()
            .cacheDir.toPath(), "chat-test")
        try {
            FileManagementSystem(root).use { files ->
                val access = ChatAccess(null, root.toString(), { changeChatFile(files, it) }, {})
                val calls = listOf(
                    """ASTRA_TOOL {"name":"CREATE","input":"src/a.txt","replacement":"hello"}""",
                    """ASTRA_TOOL {"name":"MOVE","input":"src/a.txt","replacement":"out/b.txt"}""",
                    """ASTRA_TOOL {"name":"WRITE","input":"out/b.txt","replacement":"edited"}""",
                    """ASTRA_TOOL {"name":"DELETE","input":"out/b.txt"}"""
                )
                val actions = mutableListOf<MessageActivity>()
                var prompts = 0
                kotlinx.coroutines.runBlocking {
                    toolTurn("change",ChatTool.entries.toSet(),"test",access,
                        { title,_,_ -> prompts++; assertEquals(ChatTool.DELETE.label,title); true },
                        { actions += it }, permissions = ChatPermissions(AccessLevel.CUSTOM, setOf(Grant.WRITE, Grant.MOVE))) {
                        when (actions.size) {
                            1 -> {
                                assertEquals("hello", files.readText("src/a.txt").text)
                                assertTrue(org.json.JSONObject.quote("Created src/a.txt") in it)
                            }
                            2 -> {
                                assertTrue(!files.exists("src/a.txt"))
                                assertEquals("hello", files.readText("out/b.txt").text)
                            }
                            3 -> assertEquals("edited", files.readText("out/b.txt").text)
                        }
                        calls.getOrNull(actions.size) ?: "Done"
                    }
                }
                assertEquals(1, prompts)
                assertEquals(listOf(ActivityKind.CREATED, ActivityKind.MOVED, ActivityKind.EDITED, ActivityKind.REMOVED),
                    actions.map { it.kind })
                assertTrue(actions.all { it.succeeded })
                assertTrue(!files.exists("out/b.txt"))
                assertTrue(runCatching { changeChatFile(files, ToolCall(ChatTool.CREATE, "../oops", "bad")) }.isFailure)
                assertTrue(runCatching { packageCommand("git; touch invalid") }.isFailure)
                val before = chatSnapshot(files)
                java.io.File(root.toFile(),"out/result.txt").writeText("OK")
                val created = chatChanges(before, chatSnapshot(files)).single()
                assertEquals("out/result.txt", created.detail)
                assertEquals(ActivityKind.CREATED, created.kind)
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test
    fun uploadBudgetChecksExactBoundaryAndUnknownLengths() {
        val route = ChatRoute(com.astracode.connectors.AiProvider.OPENAI, "model")
        val exact = ChatFile(android.net.Uri.parse("content://test/example"), "example.txt", "text/plain", 25L*1024*1024)
        assertEquals(null, fileProblem(listOf(exact), route, false))
        assertTrue(fileProblem(listOf(exact, exact.copy(size = 1L)), route, false) != null)
        assertEquals(AI_UPLOAD_BYTES, excerptLimit(listOf(exact), false))
        val text = "abc ".repeat(160000)
        assertEquals(text, TextUploadBudget().read(text.byteInputStream()))
    }

    @Test
    fun delayedWireFramesAppearBeforeProviderFinishesAndChatRemainsResponsive() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "actual-stream-fixture-"+java.util.UUID.randomUUID()
        val prefs = context.getSharedPreferences(workspace, Context.MODE_PRIVATE)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture-model").commit()
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        val release=java.util.concurrent.CountDownLatch(1)
        val finish=java.util.concurrent.CountDownLatch(1)
        val source=object:ChatReplySource {
            override fun configured(provider:com.astracode.connectors.AiProvider)=true
            override fun send(provider:com.astracode.connectors.AiProvider,model:String,baseUrl:String,history:String,
                prompt:String,media:List<com.astracode.connectors.ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                check(!literalOnly)
                check(!android.os.Looper.getMainLooper().isCurrentThread)
                val accumulator=com.astracode.connectors.AiStreamAccumulator(provider)
                fun event(value:String){
                    val json=org.json.JSONObject().put("type","response.output_text.delta").put("delta",value)
                    val frame="data: "+json.toString()+"\n\n"
                    com.astracode.connectors.AiSseReader.read(frame.reader().buffered(),accumulator,onEvent)
                }
                event("First real chunk.\n\n````markdown\n```kt\nval multiply = *")
                check(release.await(25,java.util.concurrent.TimeUnit.SECONDS))
                event("\n```\n````\n\n"+"## Real code\n\n```kt\n"+"val sample = 123\n".repeat(400)+"```\n\nSecond real chunk.")
                check(finish.await(25,java.util.concurrent.TimeUnit.SECONDS))
                event("\n\nFinal real chunk.")
                return accumulator.result().text
            }
        }
        try{
            composeRule.setContent{AstraCodeTheme{AiChatScreen(workspace,initialPrompt="Stream fixture",
                assistant=assistant,conversationStore=store,preferences=prefs,replySource=source)}}
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.waitUntil(10_000){
                composeRule.onAllNodesWithText("First real chunk.",substring=true).fetchSemanticsNodes().isNotEmpty()
            }
            // The provider is deliberately still waiting. The nested, shorter
            // fence is literal code in the outer Markdown box; a trailing
            // operator must already be shown before the next wire frame.
            composeRule.waitUntil(10_000){
                runCatching { composeRule.onNodeWithTag("chat-live-code-page",useUnmergedTree=true)
                    .assertTextContains("val multiply = *",substring=true) }.isSuccess
            }
            composeRule.onNodeWithText("Second real chunk.",substring=true).assertDoesNotExist()
            composeRule.onNodeWithContentDescription("Stop response").assertIsEnabled()
            release.countDown()
            composeRule.waitUntil(10_000){
                composeRule.onAllNodesWithText("Second real chunk.",substring=true).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Final real chunk.",substring=true).assertDoesNotExist()
            composeRule.onNodeWithContentDescription("Stop response").assertIsEnabled()
            finish.countDown()
            composeRule.waitUntil(10_000){store.listThreads(workspace).firstOrNull()?.let{thread->
                store.loadMessages(thread.id).any{it.role==AiConversationRole.ASSISTANT &&
                    it.content.startsWith("First real chunk.") && it.content.endsWith("Final real chunk.")}
            }==true}
        }finally{
            release.countDown();finish.countDown()
            store.listThreads(workspace).forEach{store.deleteThread(it.id)}
            store.close();prefs.edit().clear().commit()
        }
    }

    @Test
    fun providerPublicRefusalIsSavedAsFinalChatReplyWithoutResending() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="public-refusal-"+java.util.UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture-model").commit()
        val store=AiConversationStore(context)
        val requests=java.util.concurrent.atomic.AtomicInteger()
        val answer="I cannot help with that request."
        val source=object:ChatReplySource {
            override fun configured(provider:com.astracode.connectors.AiProvider)=true
            override fun send(provider:com.astracode.connectors.AiProvider,model:String,baseUrl:String,history:String,
                prompt:String,media:List<com.astracode.connectors.ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                check(!literalOnly)
                requests.incrementAndGet()
                onEvent(AiStreamEvent.TextDelta("I cannot "))
                onEvent(AiStreamEvent.TextDelta("help with that request."))
                onEvent(AiStreamEvent.Usage(com.astracode.connectors.AiTokenUsage(inputTokens=8,outputTokens=2,totalTokens=10)))
                throw com.astracode.connectors.AiPublicRefusalReply(answer)
            }
        }
        try{
            composeRule.setContent{AstraCodeTheme{AiChatScreen(workspace,
                assistant=WorkspaceAiAssistant(context),conversationStore=store,preferences=prefs,replySource=source)}}
            composeRule.onNodeWithTag("ai-chat-composer").performTextInput("Please review this request.")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.waitUntil(10_000){store.listThreads(workspace).firstOrNull()?.let{
                store.loadMessages(it.id).any{message->message.role==AiConversationRole.ASSISTANT&&message.content==answer}
            }==true}
            val messages=store.loadMessages(store.listThreads(workspace).single().id)
            val saved=messages.single{it.role==AiConversationRole.ASSISTANT}
            assertEquals(answer,saved.content)
            assertEquals(8L,saved.inputTokens)
            assertEquals(2L,saved.outputTokens)
            assertEquals(1,requests.get())
            composeRule.waitUntil(10_000){composeRule.onAllNodesWithText(answer).fetchSemanticsNodes().isNotEmpty()}
        }finally{store.listThreads(workspace).forEach{store.deleteThread(it.id)};store.close();prefs.edit().clear().commit()}
    }

    @Test
    fun standaloneGreetingUsesOnlyLiteralTextButDevelopmentRequestKeepsContext() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="literal-fixture-"+java.util.UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val thread=store.createThread(workspace,"Earlier project")
        store.appendMessage(thread.id,AiConversationRole.USER,"Keep the Zephyr Android project.")
        prefs.edit().putString("active_ai_thread_"+workspace,thread.id).putString("chat_route","openai")
            .putString("model_openai","fixture-model").commit()
        data class Captured(val history:String,val prompt:String,val literal:Boolean,val cache:String?)
        val captured=java.util.concurrent.CopyOnWriteArrayList<Captured>()
        val source=object:ChatReplySource {
            override fun configured(provider:com.astracode.connectors.AiProvider)=true
            override fun send(provider:com.astracode.connectors.AiProvider,model:String,baseUrl:String,history:String,
                prompt:String,media:List<com.astracode.connectors.ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                captured+=Captured(history,prompt,literalOnly,cacheScope)
                val text=if(literalOnly)"Hello there!" else "A development reply."
                onEvent(AiStreamEvent.TextDelta(text));return text
            }
        }
        try{
            composeRule.setContent{AstraCodeTheme{AiChatScreen(workspace,assistant=WorkspaceAiAssistant(context),
                conversationStore=store,preferences=prefs,replySource=source,
                access=ChatAccess("Main.kt","project",{error("No tool was authorized by this response")},{}))}}
            composeRule.waitUntil(10_000){composeRule.onAllNodesWithText("Keep the Zephyr Android project.").fetchSemanticsNodes().isNotEmpty()}
            composeRule.onNodeWithTag("ai-chat-composer").performTextInput("Hello!")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.waitUntil(10_000){store.loadMessages(thread.id).any{it.content=="Hello there!"}}
            composeRule.waitUntil(10_000){composeRule.onAllNodesWithContentDescription("Send message").fetchSemanticsNodes().isNotEmpty()}
            assertEquals(Captured("","Hello!",true,null),captured.single())
            composeRule.onNodeWithTag("ai-chat-composer").performTextInput("Review the Zephyr Android source")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.waitUntil(10_000){store.loadMessages(thread.id).any{it.content=="A development reply."}}
            assertEquals(2,captured.size)
            assertFalse(captured.last().literal)
            assertTrue(captured.last().prompt.contains("Review the Zephyr Android source"))
            assertTrue(captured.last().prompt.length>"Review the Zephyr Android source".length)
            assertTrue(captured.last().history.contains("Zephyr"))
        }finally{store.listThreads(workspace).forEach{store.deleteThread(it.id)};store.close();prefs.edit().clear().commit()}
    }

    @Test
    fun partialMarkdownHidesControlCharactersAndKeepsCode() {
        assertEquals("",previewMarkdown("##"))
        assertEquals("",previewMarkdown("ASTRA_TOOL {"))
        assertEquals("Title",parseChatMarkdown(previewMarkdown("## Title")).text)
        assertEquals("Answer",parseChatMarkdown(previewMarkdown("**Answer*")).text)
        assertEquals("Answer",parseChatMarkdown(previewMarkdown("**Answer")).text)
        assertEquals("x * y",responseBlocks(previewMarkdown("```kt\nx * y")).single().text.text)
    }

    @Test
    fun attachmentUsesBoundedReadsForLargeFiles() {
        var bytes = 0L
        val input = object : java.io.InputStream() {
            override fun read(): Int = if (bytes++ < 1073741824L) 'a'.code else -1
        }
        assertTrue(readExcerpt(input,8192).endsWith("[Excerpt ends here]"))
        assertEquals(8193L,bytes)
        val clip = ChatFile(android.net.Uri.parse("content://test/clip"),"clip.mp4","video/mp4",1073741824L)
        assertEquals("video",clip.kind)
        assertEquals(null,fileProblem(listOf(clip),ChatRoute(com.astracode.connectors.AiProvider.GOOGLE_GEMINI,"video"),false))
        assertTrue(fileProblem(listOf(clip),ChatRoute(com.astracode.connectors.AiProvider.OPENAI,"text"),false) != null)
    }

    @Test
    fun invalidUtf8AttachmentNeverReachesProviderAndReviewedRetryUsesRedactedUnicodeSource() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "attachment-fixture-" + java.util.UUID.randomUUID()
        val prefs = context.getSharedPreferences(workspace, Context.MODE_PRIVATE)
        val store = AiConversationStore(context)
        val directory = java.io.File(context.cacheDir, "preview-apks/$workspace").apply {
            check(mkdirs())
        }
        val token = "sk-" + "A".repeat(30)
        val file = java.io.File(directory, "source-$token." + "x".repeat(160) + ".kt")
        file.writeBytes(byteArrayOf(65, 0xc3.toByte(), 40, 66))
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".previewfiles", file)
        // An attachment-only request has a generated wire prompt, not an editable draft.
        val drafts = ChatDrafts()
        // Use the real resolver and attachment inspection; bypass only Android's
        // external document-picker UI to exercise the actual consent/send path.
        val inspected = ChatFile.inspect(context, uri)
        assertTrue(inspected.name.contains("[REDACTED]"))
        assertFalse(inspected.name.endsWith(".kt"))
        // Some Android document providers omit the source MIME type.
        // Preserve classification from the pre-redaction extension only.
        val attachment = inspected.copy(mime = "application/octet-stream")
        assertEquals("text", attachment.kind)
        drafts.attachments[null] = listOf(attachment)
        val sent = java.util.concurrent.CopyOnWriteArrayList<String>()
        val source = object : ChatReplySource {
            override fun configured(provider: com.astracode.connectors.AiProvider) = true
            override fun send(provider: com.astracode.connectors.AiProvider, model: String, baseUrl: String,
                history: String, prompt: String, media: List<com.astracode.connectors.ChatMedia>,
                cacheScope: String?, literalOnly: Boolean, onEvent: (AiStreamEvent) -> Unit): String {
                sent += prompt
                assertFalse(literalOnly)
                onEvent(AiStreamEvent.TextDelta("Reviewed attachment."))
                return "Reviewed attachment."
            }
        }
        prefs.edit().putString("chat_route", "openai").putString("model_openai", "fixture-model").commit()
        try {
            composeRule.setContent { AstraCodeTheme {
                AiChatScreen(workspace, assistant = WorkspaceAiAssistant(context), conversationStore = store,
                    preferences = prefs, draftStore = drafts, replySource = source)
            } }
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.onNodeWithText("Send files").performClick()
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText("Choose a nonempty UTF-8 file.").fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithContentDescription("Send message").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(sent.isEmpty())
            assertTrue(store.listThreads(workspace).isEmpty())
            composeRule.onNodeWithTag("ai-chat-composer").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Send message").assertIsEnabled()
            composeRule.runOnIdle {
                assertEquals("Preparation failure must not invent an editable prompt", "", drafts.text.value)
                assertEquals(listOf(attachment), drafts.attachments[drafts.current])
            }
            composeRule.onNodeWithContentDescription("Dismiss chat notice").performClick()
            file.writeText("fun label() = \"界😀\"")
            composeRule.onNodeWithContentDescription("Send message").performClick()
            composeRule.onNodeWithText("Send files").performClick()
            composeRule.waitUntil(10_000) {
                store.listThreads(workspace).firstOrNull()?.let { thread ->
                    store.loadMessages(thread.id).any { it.content == "Reviewed attachment." }
                } == true
            }
            val prompt = sent.single()
            assertTrue(prompt.contains("Describe the attached files."))
            assertTrue(prompt.contains("Reference file " + attachment.name))
            assertTrue(prompt.contains("fun label() = \"界😀\""))
            assertFalse(prompt.contains(token))
            assertFalse(prompt.contains('\ufffd'))
            val thread = store.listThreads(workspace).single()
            assertFalse(store.loadMessages(thread.id).any { it.content.contains(token) })
        } finally {
            store.listThreads(workspace).forEach { store.deleteThread(it.id) }
            store.close()
            prefs.edit().clear().commit()
            file.delete()
            directory.delete()
        }
    }

    @Test
    fun generatedMarkdownEmphasisIsConvertedToStyledText() {
        val parsed = parseChatMarkdown("**bold** *italic* _also italic_ plain_name")

        assertEquals("bold italic also italic plain_name", parsed.text)
        assertTrue(parsed.spanStyles.any { it.item.fontWeight == FontWeight.Bold && it.start == 0 && it.end == 4 })
        assertTrue(parsed.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
    }

    @Test
    fun aiSlashPromptCommandsExpandIntoActualInstructions() {
        val expanded = expandChatSlashCommand("/review fun main() {}")

        assertTrue(expanded?.contains("Review the following code") == true)
        assertTrue(expanded?.endsWith("fun main() {}") == true)
        assertEquals(null, expandChatSlashCommand("/review"))
    }
}
