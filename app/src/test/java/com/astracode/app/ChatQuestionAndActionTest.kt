package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import com.astracode.connectors.ToolPolicyDecision
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ChatQuestionAndActionTest {
    @Test fun structuredQuestionsAreStandaloneBoundedAndNeverToolRequests(){
        val request="""ASTRA_QUESTION {"question":"Which target?","options":["Android","Web"]}"""
        val question=requireNotNull(ChatQuestionProtocol.parse(request))
        assertEquals(listOf("Android","Web"),question.options)
        assertEquals("Which target?\nChoices:\n- Android\n- Web",ChatProtocol.visible(request,false))
        assertEquals(question.referenceText(),ChatProtocol.referenceText(request))
        assertEquals("",ChatProtocol.visible("ASTRA_QUEST",true))
        assertEquals("",ChatProtocol.visible(request.take(request.length-5),true))
        assertNull(ToolCall.parse(request))
        val free=requireNotNull(ChatQuestionProtocol.parse("""ASTRA_QUESTION {"question":"What should the title be?","options":[]}"""))
        assertTrue(free.options.isEmpty())
        assertTrue(requireNotNull(ChatQuestionProtocol.parse("Which title should I use?")).options.isEmpty())
        assertNull(ChatQuestionProtocol.parse("Some explanatory text.\nWhich title should I use?"))
        assertNull(ChatQuestionProtocol.parse("```json\n$request\n```"))
        assertNull(ChatQuestionProtocol.parse("$request\nASTRA_TOOL {\"name\":\"LIST\",\"input\":\"\"}"))
        assertNull(ChatQuestionProtocol.parse("""ASTRA_QUESTION {"question":"Pick","options":["Only one"]}"""))
        assertNull(ChatQuestionProtocol.parse("""ASTRA_QUESTION {"question":"Pick","options":["A","a"]}"""))
        assertNull(ChatQuestionProtocol.parse("""ASTRA_QUESTION {"question":"Pick","options":["A",4]}"""))
        assertNull(ChatQuestionProtocol.parse("""ASTRA_QUESTION {"question":"Pick","options":["A","B","C","D","E","F"]}"""))
        assertNull(ChatQuestionProtocol.parse("""ASTRA_QUESTION {"question":"Pick","options":["A","B"],"command":"do"}"""))
        assertFalse(ChatProtocol.visible("""ASTRA_QUESTION {"question":"Pick","options":["A"]}""",false).contains("ASTRA_QUESTION"))
        assertEquals("My existing draft\n\nAndroid",appendChatQuestionAnswer("My existing draft","Android"))
        assertEquals("My existing draft\n\nAndroid",appendChatQuestionAnswer("My existing draft\n\nAndroid","Android"))
        assertNull(appendChatQuestionAnswer("x".repeat(30_000),"Android"))
        assertNull(appendChatQuestionAnswer(""," "))
    }

    @Test fun structuredQuestionsRejectAmbiguousOrNonJsonFrames(){
        fun parse(json:String)=ChatQuestionProtocol.parse("ASTRA_QUESTION "+json)
        assertNull(parse("""{"question":"First?","question":"Second?","options":[]}"""))
        assertNull(parse("""{"question":"First?","\u0071uestion":"Second?","options":[]}"""))
        assertNull(parse("""{"question":"First?","options":[],"options":["A","B"]}"""))
        assertNull(parse("""{"question":"First?","options":[],"\u006fptions":["A","B"]}"""))
        assertNull(parse("""{'question':'Pick?','options':[]}"""))
        assertNull(parse("""{"question":"Pick?","options":[],}"""))
        assertNull(parse("""{"question":"Pick?","options":[]}/*comment*/"""))
        assertNull(parse("""{"question":"Pick \uD800?","options":[]}"""))
        val valid=requireNotNull(parse("""{"\u0071uestion":"Pick \"one\"?","options":["A\/B","\uD83D\uDE0A"]}"""))
        assertEquals("Pick \"one\"?",valid.question)
        assertEquals(listOf("A/B","😊"),valid.options)
    }

    @Test fun fileOperationsComeFromActualResultsAndFailuresDoNotCountAsChanges()=runBlocking {
        val root=Files.createTempDirectory("chat-action-labels")
        try{
            FileManagementSystem(root).use{storage->
                val actions=mutableListOf<MessageActivity>()
                val host=ChatAccess(null,root.toString(),{call->if(call.tool==ChatTool.LIST)
                    listChatProjectFiles(storage,call.input) else changeChatFile(storage,call)},{})
                val session=ToolSession(setOf(ChatTool.LIST,ChatTool.CREATE,ChatTool.WRITE,ChatTool.DELETE),"Fixture",host,
                    approve={_,_,_->error("Full access should not ask")},record={actions+=it},
                    permissions=ChatPermissions(AccessLevel.FULL),progress={},recordPolicy={actions+=it})
                assertTrue(requireNotNull(session.run(ToolCall(ChatTool.LIST,""))).ok)
                assertTrue(requireNotNull(session.run(ToolCall(ChatTool.CREATE,"src/New.kt","val x=1"))).ok)
                assertTrue(requireNotNull(session.run(ToolCall(ChatTool.WRITE,"src/New.kt","val x=2"))).ok)
                assertEquals("val x=2",storage.readTextFresh("src/New.kt").text)
                assertTrue(requireNotNull(session.run(ToolCall(ChatTool.CREATE,"src/Old.kt","val y=3"))).ok)
                assertTrue(requireNotNull(session.run(ToolCall(ChatTool.DELETE,"src/Old.kt"))).ok)
                assertFalse(storage.exists("src/Old.kt"))
                assertFalse(requireNotNull(session.run(ToolCall(ChatTool.DELETE,"src/Old.kt"))).ok)
                assertFalse(requireNotNull(session.run(ToolCall(ChatTool.MOVE,"src/New.kt","Other.kt"))).ok)
                assertEquals(listOf(ActivityKind.LIST,ActivityKind.CREATED,ActivityKind.EDITED,
                    ActivityKind.CREATED,ActivityKind.REMOVED,ActivityKind.REMOVED,ActivityKind.MOVED),actions.map{it.kind})
                assertEquals("Listed 1 · Created 2 · Modified 1 · Deleted to Trash 1",verifiedActionSummary(actions))
                assertEquals("src/New.kt",recordedActionPath(actions[2]))
                assertNull(recordedActionPath(actions[4]))
                assertNull(recordedActionPath(actions.last()))
                assertEquals("Deleted",recordedActionLabel(MessageActivity(ActivityKind.DELETED,"src/Deleted.kt")))
                assertEquals("Modified buffer",recordedActionLabel(MessageActivity(ActivityKind.EDITED,"src/New.kt",operationLabel="Edit active file")))
                assertEquals("",verifiedActionSummary(listOf(MessageActivity(ActivityKind.CREATED,"never created",
                    succeeded=true,policyDecision=ToolPolicyDecision.Declined))))
            }
        }finally{root.toFile().deleteRecursively()}
    }
}
