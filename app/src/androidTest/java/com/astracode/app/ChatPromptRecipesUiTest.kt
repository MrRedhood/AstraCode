package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class ChatPromptRecipesUiTest {
    @get:Rule val compose=createComposeRule()

    private fun openRecipe(id:String){
        compose.waitUntil(5_000){
            runCatching{compose.onNodeWithTag("chat-recipe-list").assertIsDisplayed()}.isSuccess&&
                compose.onAllNodesWithTag("chat-recipe-directory-loading").fetchSemanticsNodes().isEmpty()
        }
        val tag="chat-recipe-"+id
        // A lazy recipe tile can exist in the loaded directory without being composed
        // at the current scroll position; locate through the actual list, not a wait
        // for off-screen semantics.
        compose.onNodeWithTag("chat-recipe-list").performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled().performClick()
    }

    @Test fun chatRecipeIsAnExplicitAppendOnlyDraftAndDoesNotCallProvider(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="recipe-chat-"+UUID.randomUUID()
        val records=ProjectRecords(context,workspace)
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val conversations=AiConversationStore(context)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val sent=java.util.concurrent.atomic.AtomicInteger(0)
        val transport=object:ChatReplySource {
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                sent.incrementAndGet();error("Recipes must not call a provider")
            }
        }
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,initialPrompt="Keep existing draft",
                assistant=WorkspaceAiAssistant(context),conversationStore=conversations,preferences=prefs,replySource=transport)}}
            compose.onNodeWithTag("chat-composer-menu").assertIsDisplayed().performClick()
            compose.onNodeWithTag("chat-prompt-recipes-open").assertIsDisplayed().performClick()
            openRecipe("builtin-diagnose")
            compose.onNodeWithTag("chat-recipe-variable-failure").performScrollTo().performTextInput("Compilation error")
            compose.onNodeWithTag("chat-recipe-variable-scope").performScrollTo().performTextInput("Main.kt")
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-recipe-insert").assertIsEnabled()}.isSuccess}
            compose.onNodeWithTag("chat-recipe-preview").performScrollTo()
                .assertTextContains("Compilation error",substring=true).assertTextContains("Main.kt",substring=true)
            compose.onNodeWithTag("chat-recipe-insert").performClick()
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("Keep existing draft",substring=true)
                .assertTextContains("Compilation error",substring=true)
            compose.runOnIdle{assertEquals(0,sent.get())}
            assertTrue(conversations.listThreads(workspace).isEmpty())
        }finally{records.save(CHAT_RECIPE_SLOT,emptyMap());conversations.close();prefs.edit().clear().commit()}
    }

    @Test fun customEncryptedRecipesPersistAndVariableValuesDoNotPersist(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="recipe-vault-"+UUID.randomUUID()
        val records=ProjectRecords(context,workspace)
        val foreignRecords=ProjectRecords(context,workspace+"-other")
        val store=ChatPromptRecipeStore(records)
        val saved=store.save(null,"Check parser","Inspect {{target}} exactly.").recipe
        assertEquals(saved,ChatPromptRecipeStore(ProjectRecords(context,workspace)).list().single())
        assertTrue(ChatPromptRecipeStore(foreignRecords).list().isEmpty())
        val encrypted=File(context.noBackupFilesDir,"project-history/"+contentId(workspace.toByteArray())+"/"+CHAT_RECIPE_SLOT)
        assertTrue(encrypted.isFile)
        assertFalse(String(encrypted.readBytes(),Charsets.UTF_8).contains("Inspect {{target}}"))
        var shown by mutableStateOf(true)
        var inserted:String?=null
        try{
            compose.setContent{AstraCodeTheme{
                if(shown)ChatPromptRecipesDialog(store,"",true,{shown=false}){value->inserted=value;shown=false;true}
                else Button({shown=true},Modifier.testTag("reopen-recipe-library")){Text("Reopen library")}
            }}
            openRecipe(saved.id)
            compose.onNodeWithTag("chat-recipe-variable-target").performScrollTo().performTextInput("src/Parser.kt")
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-recipe-insert").assertIsEnabled()}.isSuccess}
            compose.onNodeWithTag("chat-recipe-insert").performClick()
            compose.runOnIdle{assertEquals("Inspect src/Parser.kt exactly.",inserted)}
            assertEquals("Inspect {{target}} exactly.",store.list().single().body)
            compose.onNodeWithTag("reopen-recipe-library").performClick()
            openRecipe(saved.id)
            compose.onNodeWithTag("chat-recipe-insert").assertIsNotEnabled()
            compose.onNodeWithTag("chat-recipe-edit").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithTag("chat-recipe-title").performTextReplacement("Parser review")
            compose.onNodeWithTag("chat-recipe-save").performClick()
            compose.waitUntil(5_000){store.list().single().title=="Parser review"}
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-recipe-delete").fetchSemanticsNodes().isNotEmpty()}
            try{store.save(saved,"Stale edit","Old source");fail("Expected optimistic conflict")}
            catch(_:IllegalArgumentException){}
            compose.onNodeWithTag("chat-recipe-delete").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithTag("chat-recipe-confirm-delete").performClick()
            compose.waitUntil(5_000){store.list().isEmpty()}
            assertTrue(ChatPromptRecipeStore(foreignRecords).list().isEmpty())
        }finally{records.save(CHAT_RECIPE_SLOT,emptyMap());foreignRecords.save(CHAT_RECIPE_SLOT,emptyMap())}
    }

    @Test fun editorSavesAUserTemplateThenReopensWithRealVariables(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="recipe-editor-"+UUID.randomUUID()
        val records=ProjectRecords(context,workspace)
        val store=ChatPromptRecipeStore(records)
        val original="Review {{path}} for correctness."
        try{
            compose.setContent{AstraCodeTheme{ChatPromptRecipesDialog(store,original,true,{},{false})}}
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("chat-recipe-save-draft").assertIsEnabled()}.isSuccess}
            compose.onNodeWithTag("chat-recipe-save-draft").performClick()
            compose.onNodeWithTag("chat-recipe-title").performTextReplacement("Reusable source review")
            compose.onNodeWithTag("chat-recipe-body").assertTextContains(original,substring=true)
            compose.onNodeWithTag("chat-recipe-save").performClick()
            compose.waitUntil(5_000){store.list().singleOrNull()?.title=="Reusable source review"}
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-recipe-variable-path").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-recipe-variable-path").assertExists()
            assertEquals(original,store.list().single().body)
        }finally{records.save(CHAT_RECIPE_SLOT,emptyMap())}
    }
}
