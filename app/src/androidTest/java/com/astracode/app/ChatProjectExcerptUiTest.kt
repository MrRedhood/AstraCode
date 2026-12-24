package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class ChatProjectExcerptUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun exactSelectedSourceEntersDraftButNeverCallsModel(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="excerpt-chat-"+UUID.randomUUID()
        val dir=File(context.cacheDir,workspace).apply{mkdirs()}
        val file=File(dir,"Main.kt").apply{writeText("before\nval important = true\nafter\n")}
        val storage=FileManagementSystem(dir.toPath())
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val conversations=AiConversationStore(context)
        val sent=java.util.concurrent.atomic.AtomicInteger(0)
        prefs.edit().putString("chat_route","openai").putString("model_openai","fixture").commit()
        val transport=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                sent.incrementAndGet();error("Excerpt insertion cannot call model")
            }
        }
        try{
            compose.setContent{AstraCodeTheme{AiChatScreen(workspace,initialPrompt="Keep my task",
                assistant=WorkspaceAiAssistant(context),conversationStore=conversations,preferences=prefs,
                access=ChatAccess(editor=null,directory="",execute={error("No chat tools")},openTerminal={},excerptStorage=storage),
                replySource=transport)}}
            compose.onNodeWithContentDescription("Attach text or dictate").performClick()
            compose.onNodeWithTag("chat-project-excerpt-open").performScrollTo().performClick()
            compose.onNodeWithTag("chat-excerpt-path").performTextInput("Main.kt")
            compose.onNodeWithTag("chat-excerpt-open").performScrollTo().performClick()
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-excerpt-first").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-excerpt-first").performScrollTo().performTextReplacement("2")
            compose.onNodeWithTag("chat-excerpt-last").performScrollTo().performTextReplacement("2")
            compose.onNodeWithTag("chat-excerpt-preview").performScrollTo().performClick()
            compose.onNodeWithTag("chat-excerpt-body").performScrollTo()
            compose.onNodeWithText("val important = true",substring=true).assertExists()
            compose.onNodeWithTag("chat-excerpt-insert").performScrollTo().performClick()
            compose.waitUntil(5_000){runCatching{compose.onNodeWithTag("ai-chat-composer").assertTextContains("val important = true",substring=true)}.isSuccess}
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("Keep my task",substring=true)
            assertEquals(0,sent.get());assertTrue(conversations.listThreads(workspace).isEmpty())
            assertEquals("before\nval important = true\nafter\n",file.readText())
        }finally{conversations.close();storage.close();dir.deleteRecursively();prefs.edit().clear().commit()}
    }

    @Test fun sourceChangeBetweenPreviewAndInsertNeedsNewReview(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val dir=File(context.cacheDir,"excerpt-stale-"+UUID.randomUUID()).apply{mkdirs()}
        val file=File(dir,"Main.kt").apply{writeText("val x = 1\n")}
        val storage=FileManagementSystem(dir.toPath())
        var inserted:String?=null
        try{
            compose.setContent{AstraCodeTheme{ChatProjectExcerptDialog(storage,"",true,{}){inserted=it;true}}}
            compose.onNodeWithTag("chat-excerpt-path").performTextInput("Main.kt")
            compose.onNodeWithTag("chat-excerpt-open").performScrollTo().performClick()
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-excerpt-preview").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-excerpt-preview").performScrollTo().performClick()
            file.writeText("val x = 2\n")
            compose.onNodeWithTag("chat-excerpt-insert").performScrollTo().performClick()
            compose.waitUntil(5_000){compose.onAllNodesWithText("Saved source changed",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.runOnIdle{assertNull(inserted)}
            compose.onNodeWithTag("chat-excerpt-insert").assertDoesNotExist()
            compose.onNodeWithTag("chat-excerpt-open").performScrollTo().performClick()
            compose.waitUntil(5_000){compose.onAllNodesWithTag("chat-excerpt-preview").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("chat-excerpt-preview").performScrollTo().performClick()
            compose.onNodeWithTag("chat-excerpt-insert").performScrollTo().performClick()
            compose.waitUntil(5_000){inserted?.contains("val x = 2")==true}
            assertFalse(inserted!!.contains("val x = 1"))
        }finally{storage.close();dir.deleteRecursively()}
    }
}
