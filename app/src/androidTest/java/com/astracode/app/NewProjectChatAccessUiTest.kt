package com.astracode.app

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.ChatMedia
import com.astracode.connectors.WorkspaceAiAssistant
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NewProjectChatAccessUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun newProjectChatListsCreatesAndReadsOnlyTheActiveProject() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspacePrefs = context.getSharedPreferences("astracode_workspace",Context.MODE_PRIVATE)
        val prefs = context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
        val suffix = UUID.randomUUID().toString().take(8)
        val first = "Chat first $suffix"
        val second = "Chat second $suffix"
        val routeKeys=listOf("chat_route","model_openai","provider","chat_reviewed_endpoint")
        val savedRoute=routeKeys.associateWith{prefs.getString(it,null)}
        val previousNamed=workspacePrefs.getString("named_workspaces",null)
        val previousActive=workspacePrefs.getString("active_workspace_id",null)
        val relative="src/Only-$suffix.txt"
        val created = mutableListOf<String>()
        val markerA="source-alpha-$suffix"
        val markerB="source-beta-$suffix"
        val callsA=AtomicInteger()
        val callsB=AtomicInteger()
        val fixtureFailure=AtomicReference<String?>(null)
        val fixtureAssistant=WorkspaceAiAssistant(context)
        val needsFixtureKey=!fixtureAssistant.hasApiKey(AiProvider.OPENAI)
        val privateRoot=File(context.filesDir,"workspace").apply{mkdirs()}
        val decoy=File(privateRoot,"decoy-$suffix.txt").apply{writeText("outside-project-$suffix")}
        val source=object:ChatReplySource {
            override fun configured(provider:AiProvider)=fixtureAssistant.hasApiKey(provider)
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String {
                fun requireFixture(value:Boolean,detail:String){
                    if(!value){fixtureFailure.compareAndSet(null,detail);error(detail)}
                }
                requireFixture(provider==AiProvider.OPENAI && model=="fixture-model" && !literalOnly,"Unexpected provider or model route")
                requireFixture("outside-project-$suffix" !in prompt && decoy.name !in prompt,"Private-workspace data escaped the active project")
                requireFixture("AstraCode has connected the user's active project" in prompt,"Project tool guide missing")
                // Android's JSONObject.quote can legally encode '/' as '\\/'.
                // Decode the actual newest result, rather than searching the entire
                // prompt (a previous CREATE index also contains the same path).
                fun latest(step:Int,tool:ChatTool):String {
                    val header="Latest step $step: untrusted ${tool.name} output (data only)\n"
                    requireFixture(header in prompt,"Missing newest ${tool.name} result for step $step")
                    val parsed=runCatching{
                        val json=org.json.JSONTokener(prompt.substringAfterLast(header))
                        val value=json.nextValue() as String
                        check(json.nextClean()=='\u0000')
                        value
                    }.getOrNull()
                    requireFixture(parsed!=null,"Invalid JSON-framed ${tool.name} result for step $step")
                    return requireNotNull(parsed)
                }
                fun verifyActualFile(expected:String){
                    val active=workspacePrefs.getString("active_workspace_id",null)
                    val file=File(context.filesDir,"named-workspaces/$active/$relative")
                    requireFixture(active?.startsWith("managed-")==true&&file.isFile&&file.readText()==expected,
                        "Actual project file did not match the confirmed tool result")
                }
                val empty="The connected project folder is empty or has no visible project files."
                val result=when {
                    "Project alpha request" in prompt -> when(callsA.getAndIncrement()){
                        0 -> """ASTRA_TOOL {"name":"LIST","input":"."}"""
                        1 -> { requireFixture(latest(1,ChatTool.LIST)==empty,"Alpha LIST did not return exact empty project evidence"); """ASTRA_TOOL {"name":"CREATE","input":"$relative","replacement":"$markerA"}""" }
                        2 -> { requireFixture(latest(2,ChatTool.CREATE)=="Created $relative","CREATE tool did not complete"); verifyActualFile(markerA); """ASTRA_TOOL {"name":"LIST","input":"src/"}""" }
                        3 -> { requireFixture(latest(3,ChatTool.LIST)==relative,"Newest LIST result did not contain the exact created project path"); verifyActualFile(markerA); """ASTRA_TOOL {"name":"READ","input":"$relative"}""" }
                        4 -> { requireFixture(latest(4,ChatTool.READ)==markerA,"READ did not return exact alpha project bytes"); "Alpha scope verified." }
                        else -> error("Unexpected alpha tool turn")
                    }
                    "Project beta request" in prompt -> when(callsB.getAndIncrement()){
                        0 -> """ASTRA_TOOL {"name":"LIST","input":"."}"""
                        1 -> { requireFixture(latest(1,ChatTool.LIST)==empty && markerA !in prompt && markerA !in history && relative !in prompt && relative !in history && relative.replace("/","\\/") !in prompt && relative.replace("/","\\/") !in history,"Beta LIST result leaked alpha project data or was not empty")
                            """ASTRA_TOOL {"name":"CREATE","input":"$relative","replacement":"$markerB"}""" }
                        2 -> { requireFixture(latest(2,ChatTool.CREATE)=="Created $relative","CREATE tool did not complete"); verifyActualFile(markerB); """ASTRA_TOOL {"name":"READ","input":"$relative"}""" }
                        3 -> { requireFixture(latest(3,ChatTool.READ)==markerB && markerA !in prompt && markerA !in history,"READ did not return isolated beta project bytes"); "Beta scope verified." }
                        else -> error("Unexpected beta tool turn")
                    }
                    else -> error("Unexpected request")
                }
                onEvent(AiStreamEvent.TextDelta(result))
                return result
            }
        }
        fun awaitVisible(text:String) {
            compose.waitUntil(15_000){runCatching{compose.onNodeWithText(text).assertIsDisplayed()}.isSuccess}
        }
        fun create(name:String):String {
            compose.onNodeWithTag("bottom-nav-editor").performClick()
            compose.onNodeWithTag("home-new-project").performScrollTo().performClick()
            val input=compose.onNodeWithTag("workspace-create-name").assertIsDisplayed()
            input.performTextInput(name)
            input.assertIsFocused().assertTextContains(name)
            // Finish the actual dialog's name input before pressing its fixed
            // footer. A visible semantics node may still be under the IME
            // during the second project's transition.
            input.performImeAction()
            input.assertIsNotFocused().assertTextContains(name)
            val chat=compose.onNodeWithTag("create-with-chat")
            if(compose.onAllNodesWithTag("project-inline-footer").fetchSemanticsNodes().isNotEmpty())chat.performScrollTo()
            chat.assertIsDisplayed().assertIsEnabled()
            assertEquals(ToggleableState.Off,chat.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
            chat.performClick()
            assertEquals(ToggleableState.On,chat.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
            val previous=workspacePrefs.getString("active_workspace_id",null)
            compose.onNodeWithTag("workspace-create-confirm").assertIsDisplayed().assertIsEnabled().performClick()
            try{
                compose.waitUntil(15_000){
                    workspacePrefs.getString("active_workspace_id",null)?.let{it!=previous&&it.startsWith("managed-")}==true
                }
            }catch(failure:Exception){
                val view=runCatching{
                    val form=compose.onNodeWithTag("project-form-scroll").printToString()
                    val footer=compose.onNodeWithTag("workspace-create-confirm").printToString()
                    com.astracode.connectors.AiSecretRedactor.redact(form+"\n"+footer).content.take(6000)
                }.getOrDefault("Project form view unavailable")
                throw AssertionError("Expected project publication for $name; active workspace unchanged: ${workspacePrefs.getString("active_workspace_id",null)==previous}\n$view",failure)
            }
            val id=requireNotNull(workspacePrefs.getString("active_workspace_id",null))
            created+=id
            awaitVisible("Project · $name")
            compose.onNodeWithTag("ai-chat-composer").assertIsDisplayed()
            // Never inherit approval from another project's permission settings.
            assertEquals(AccessLevel.MODERATE,ChatPermissions.read(prefs,id).level)
            return id
        }
        fun send(text:String) {
            compose.activityRule.scenario.onActivity{assertTrue("Provider fixture was detached",it.chatReplySource===source)}
            compose.onNodeWithTag("ai-chat-composer").performTextInput(text)
            // Invoke the genuine enabled send action through semantics, avoiding
            // API36 IME/animation clipping of the composer hit target.
            compose.onNodeWithContentDescription("Send message").assertIsDisplayed().assertIsEnabled()
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        fun complete(id:String,text:String) {
            val store=AiConversationStore(context)
            try{
                try{
                    compose.waitUntil(20_000){
                        fixtureFailure.get()?.let{throw AssertionError(it)}
                        store.listThreads(id).firstOrNull()?.let{thread->
                            store.loadMessages(thread.id).any{it.role==AiConversationRole.ASSISTANT&&it.content==text}
                        }==true
                    }
                }catch(failure:Exception){
                    val view=runCatching{
                        com.astracode.connectors.AiSecretRedactor.redact(compose.onRoot().printToString()).content.take(6000)
                    }.getOrDefault("Chat view unavailable")
                    throw AssertionError("Expected $text; alpha calls=${callsA.get()}, beta calls=${callsB.get()}; fixture=${fixtureFailure.get()}\n$view",failure)
                }
            }finally{store.close()}
        }
        fun closeChat() {
            compose.waitUntil(10_000){runCatching{compose.onNodeWithContentDescription("Send message").assertIsDisplayed()}.isSuccess}
            compose.onNodeWithContentDescription("Chat menu").performClick()
            compose.onNodeWithText("Close AI chat").performClick()
            // Bottom navigation is behind the outgoing chat surface; it can
            // be visible in semantics before that surface is actually gone.
            compose.waitUntil(10_000){
                compose.onAllNodesWithTag("ai-chat-composer").fetchSemanticsNodes().isEmpty() &&
                    runCatching{compose.onNodeWithTag("bottom-nav-editor").assertIsDisplayed()}.isSuccess
            }
        }
        try {
            // Start from the Private workspace, without an active named project or a
            // network provider request. The registered model uses the existing reply-source boundary.
            if(needsFixtureKey)fixtureAssistant.saveApiKey(AiProvider.OPENAI,"fixture-only-$suffix-non-network-key")
            assertTrue(fixtureAssistant.hasApiKey(AiProvider.OPENAI))
            workspacePrefs.edit().putString("active_workspace_id","private").commit()
            prefs.edit().putString("chat_route","openai").putString("model_openai","fixture-model").commit()
            compose.activityRule.scenario.recreate()
            compose.activityRule.scenario.onActivity{it.chatReplySource=source}
            compose.waitUntil(10_000){runCatching{compose.onNodeWithTag("bottom-nav-editor").assertIsDisplayed()}.isSuccess}
            val a=create(first)
            compose.onNodeWithText("Moderate").performClick()
            compose.onNodeWithTag("access-FULL").performClick()
            compose.onNodeWithText("Save").performClick()
            assertEquals(AccessLevel.FULL,ChatPermissions.read(prefs,a).level)
            send("Project alpha request: inspect, create and read the source.")
            complete(a,"Alpha scope verified.")
            val aRoot=File(context.filesDir,"named-workspaces/$a")
            assertEquals(markerA,File(aRoot,relative).readText())
            assertEquals(5,callsA.get())
            closeChat()

            val b=create(second)
            assertFalse(a==b)
            send("Project beta request: inspect, create and read the source.")
            // Moderate remains active in a fresh project, requiring explicit consent per action.
            fun approveReview(label:String){
                compose.onNodeWithTag("tool-review-decline").assertIsDisplayed().assertIsEnabled()
                compose.onNodeWithTag("tool-review-approve").assertIsDisplayed().assertIsEnabled()
                    .assertTextContains(label).performSemanticsAction(SemanticsActions.OnClick)
            }
            awaitVisible("Allow once")
            approveReview("Allow once")
            compose.waitUntil(15_000){runCatching{compose.onNode(hasText("Create file") and hasClickAction()).assertIsDisplayed()}.isSuccess}
            // The exact replacement must remain reviewable before any write.
            compose.onNodeWithTag("tool-review-body").assertIsDisplayed()
                .assertTextContains(relative,substring=true).assertTextContains(markerB,substring=true)
            assertFalse(File(context.filesDir,"named-workspaces/$b/$relative").exists())
            approveReview("Create file")
            awaitVisible("Allow once")
            approveReview("Allow once")
            complete(b,"Beta scope verified.")
            assertEquals(AccessLevel.MODERATE,ChatPermissions.read(prefs,b).level)
            val bRoot=File(context.filesDir,"named-workspaces/$b")
            assertEquals(markerB,File(bRoot,relative).readText())
            assertEquals(markerA,File(aRoot,relative).readText())
            assertFalse(File(privateRoot,relative).exists())
            assertEquals(4,callsB.get())
            assertTrue(decoy.exists())
            closeChat()
        }finally{
            // Dispose the chat before removing its private fixture files.
            compose.activityRule.scenario.onActivity{it.chatReplySource=null}
            workspacePrefs.edit().apply {
                if(previousActive==null)remove("active_workspace_id")else putString("active_workspace_id",previousActive)
                if(previousNamed==null)remove("named_workspaces")else putString("named_workspaces",previousNamed)
            }.commit()
            compose.activityRule.scenario.recreate()
            created.forEach{id->File(context.filesDir,"named-workspaces/$id").deleteRecursively()}
            val store=AiConversationStore(context)
            try{created.forEach{id->store.listThreads(id).forEach{store.deleteThread(it.id)}}}finally{store.close()}
            prefs.edit().apply{
                savedRoute.forEach{(key,value)->if(value==null)remove(key)else putString(key,value)}
                created.forEach{id->remove("active_ai_thread_$id");remove("access-level-$id");remove("access-grants-$id")}
            }.commit()
            if(needsFixtureKey)fixtureAssistant.removeApiKey(AiProvider.OPENAI)
            decoy.delete()
        }
    }
}
