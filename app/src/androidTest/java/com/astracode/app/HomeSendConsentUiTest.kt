package com.astracode.app

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.ChatMedia
import com.astracode.connectors.WorkspaceAiAssistant
import com.astracode.ui.theme.AstraCodeTheme
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HomeSendConsentUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun homeIntentStillRequiresAttachmentConsentAndCancelDoesNotResend(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace="home-send-consent-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(workspace,Context.MODE_PRIVATE)
        val store=AiConversationStore(context)
        val assistant=WorkspaceAiAssistant(context)
        val route=ChatRoute(AiProvider.OPENAI,"home-fixture")
        assertTrue(prefs.edit().putString("chat_route","openai").putString("model_openai",route.model).commit())
        val drafts=ChatDrafts(null,"hello")
        // Only the document descriptor participates in this cancelled review;
        // the file never needs to be read and no model call is authorized.
        val attachment=ChatFile(Uri.parse("content://example/home-consent"),"fixture.txt","text/plain",10)
        drafts.attachments[null]=listOf(attachment)
        var request by mutableStateOf<HomeChatSend?>(HomeChatSend(workspace,null,drafts,route,"",false,
            "hello",listOf(attachment),false))
        val calls=AtomicInteger()
        val source=object:ChatReplySource{
            override fun configured(provider:AiProvider)=true
            override fun send(provider:AiProvider,model:String,baseUrl:String,history:String,prompt:String,
                media:List<ChatMedia>,cacheScope:String?,literalOnly:Boolean,onEvent:(AiStreamEvent)->Unit):String{
                calls.incrementAndGet();error("An unapproved attachment cannot be sent")
            }
        }
        try{
            compose.setContent{AstraCodeTheme{
                AiChatScreen(workspace,assistant=assistant,conversationStore=store,
                    preferences=prefs,draftStore=drafts,replySource=source,homeSendRequest=request,
                    onHomeSendConsumed={if(request===it)request=null})
            }}
            compose.onNodeWithText("Review model quota").assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            compose.onNodeWithText("Review model quota").assertDoesNotExist()
            compose.onNodeWithTag("ai-chat-composer").assertTextContains("hello")
            compose.runOnIdle{
                assertNull(request)
                assertEquals(listOf(attachment),drafts.attachments[null])
                assertEquals(0,calls.get())
            }
            assertTrue(store.listThreads(workspace).isEmpty())
        }finally{
            store.close()
            prefs.edit().clear().commit()
        }
    }

    @Test fun oneShotIsScopedToExactRoutePlanConversationAndLiveDraft(){
        val route=ChatRoute(AiProvider.OPENAI,"home-fixture")
        val drafts=ChatDrafts("thread","exact")
        val files=emptyList<ChatFile>()
        val request=HomeChatSend("workspace","thread",drafts,route,"",true,"exact",files,false)
        assertTrue(request.matches("workspace","thread",drafts,route,"",true))
        assertFalse(request.matches("other","thread",drafts,route,"",true))
        assertFalse(request.matches("workspace","other",drafts,route,"",true))
        assertFalse(request.matches("workspace","thread",ChatDrafts("thread","exact"),route,"",true))
        assertFalse(request.matches("workspace","thread",drafts,route.copy(model="changed"),"",true))
        assertFalse(request.matches("workspace","thread",drafts,route,"changed",true))
        assertFalse(request.matches("workspace","thread",drafts,route,"",false))
        drafts.text.value="changed"
        assertFalse(request.matches("workspace","thread",drafts,route,"",true))
        drafts.text.value="exact"
        drafts.attachments["thread"]=listOf(ChatFile(Uri.parse("content://example/replaced"),"new.txt","text/plain",3))
        assertFalse(request.matches("workspace","thread",drafts,route,"",true))
        drafts.attachments.remove("thread")
        drafts.select("other")
        assertFalse(request.matches("workspace","thread",drafts,route,"",true))
        assertTrue(request.claim())
        assertFalse(request.claim())
        assertEquals(PreparedHomePrompt("exact request",false),prepareHomePrompt("Build","exact request",""))
        assertEquals(PreparedHomePrompt("exact request",false),prepareHomePrompt("Generate","exact request",""))
        assertEquals(PreparedHomePrompt("Help me debug this.\nexact request",false),prepareHomePrompt("Debug","exact request",""))
        assertEquals(PreparedHomePrompt("existing\nexact request",true),prepareHomePrompt("Build","exact request","existing"))
    }
}
