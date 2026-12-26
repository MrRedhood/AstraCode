package com.astracode.app

import com.astracode.connectors.AiConversationMessage
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.DeveloperExtension
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LeanChatPlanningTest {
    private fun row(id:Long,role:AiConversationRole,body:String,thread:String="chat")=
        AiConversationMessage(id,thread,role,body,null,null,id,null,null)

    @Test fun inheritedSkillsAndOlderDialogueAreOnDemandRatherThanInjected(){
        val task="Review invoice adapter Android parser"
        val skills=(1..10).map{i->DeveloperExtension("Invoice adapter $i","1","skill-$i",
            skill="Invoice Android parser $i instruction. "+"adapter data ".repeat(120))}
        val oldSkills=prepareEfficientSkillContext(task,task,skills)
        val leanSkills=prepareEfficientSkillContext(task,task,skills,onDemand=true)
        assertEquals(task,leanSkills.text)
        assertTrue(leanSkills.includedIds.isEmpty())
        assertEquals(0,leanSkills.totalAddedBytes)
        val explicit=prepareEfficientSkillContext(task,task,skills,setOf(skills.first().id),onDemand=true)
        assertEquals(setOf(skills.first().id),explicit.includedIds)
        assertTrue(explicit.text.contains(requireNotNull(skills.first().skill)))
        assertFalse(explicit.text.contains(requireNotNull(skills.last().skill)))
        assertEquals(0,explicit.optionalBytes)
        assertEquals(0,explicit.catalogBytes)
        val many=(1..259).map{i->DeveloperExtension("Inherited $i","1","large-$i",skill="Small instruction")}
        assertEquals(task,prepareEfficientSkillContext(task,task,many,onDemand=true).text)
        assertEquals(setOf(many.first().id),prepareEfficientSkillContext(task,task,many,setOf(many.first().id),onDemand=true).includedIds)

        val cache=ThreadMemory("chat")
        val older=(1L..8L).map{row(it,AiConversationRole.USER,"Invoice adapter older marker $it. "+"old parser context ".repeat(200))}
        val recent=(9L..12L).map{row(it,if(it%2L==0L)AiConversationRole.ASSISTANT else AiConversationRole.USER,
            "Recent dialogue $it. "+"context ".repeat(200))}
        cache.sync(older+recent+row(13,AiConversationRole.USER,"Foreign marker","other"),null)
        val old=selectTaskContext(cache.taskContextRecords(task),"",task,CHAT_OPTIONAL_MEMORY_BYTES)
        val lean=selectTaskContext(cache.leanChatRecords(task),"",task,LEAN_CHAT_MEMORY_BYTES)
        assertTrue(lean.optionalBytes<=LEAN_CHAT_MEMORY_BYTES)
        assertFalse(lean.layers.wireText().contains("older marker"))
        assertFalse(lean.layers.wireText().contains("Foreign marker"))
        assertTrue(lean.layers.wireText().contains("Recent dialogue"))
        assertTrue(cache.recall("#1@0").contains("older marker 1"))
        val oldBytes=contextUtf8(old.layers.wireText()+oldSkills.text)
        val newBytes=contextUtf8(lean.layers.wireText()+leanSkills.text)
        println("Lean chat reference fixture: old=$oldBytes bytes, compact=$newBytes bytes (excluding same tool schema).")
        assertTrue("Expected substantial irrelevant-context reduction",oldBytes>newBytes*3)
    }


    @Test fun statelessContinuationKeepsBoundedExplicitReferenceOnlyWhenRecallUnavailable(){
        val memory=ThreadMemory("chat")
        val old=row(1,AiConversationRole.ASSISTANT,"Older complete plan marker. "+"step ".repeat(1200)+"Final plan detail.")
        memory.sync(listOf(old,row(2,AiConversationRole.USER,"My latest task. "+"context ".repeat(200)),
            row(3,AiConversationRole.ASSISTANT,"Latest answer. "+"reference ".repeat(200))),null)
        assertEquals("",memory.necessaryContinuationReference("Create a new project",false))
        assertEquals("",memory.necessaryContinuationReference("Continue the previous plan",true,1))
        assertEquals("",memory.necessaryContinuationReference("Continue fetching an archive",false))
        val direct=memory.necessaryContinuationReference("Continue",false)
        assertTrue(direct.contains("My latest task"));assertTrue(direct.contains("Latest answer"))
        assertTrue(direct.contains("[excerpt]"));assertTrue(contextUtf8(direct)<=LEAN_CONTINUATION_REFERENCE_BYTES)
        val plan=memory.necessaryContinuationReference("Implement the previous plan",false,1)
        assertTrue(plan.contains("Older complete plan marker"))
        assertTrue(plan.contains("[excerpt]"));assertTrue(contextUtf8(plan)<=LEAN_CONTINUATION_REFERENCE_BYTES)
        assertFalse(plan.contains("Latest answer"))
    }

    @Test fun planCompletionRequiresExactTerminalStatusAndScopedCommittedReceipt(){
        val plan="1. Create a private starter.\n2. Run relevant tests."
        val complete=parseChatPlanReply("$plan\n$PLAN_COMPLETE_MARKER")
        assertEquals(ChatPlanStatus.Complete,complete.status)
        assertEquals(plan,complete.text)
        assertEquals(ChatPlanStatus.Pending,parseChatPlanReply(plan).status)
        assertEquals(ChatPlanStatus.Pending,parseChatPlanReply(PLAN_COMPLETE_MARKER).status)
        assertEquals(ChatPlanStatus.Pending,parseChatPlanReply("$plan\n$PLAN_COMPLETE_MARKER\nMore text.").status)
        assertEquals(ChatPlanStatus.Pending,parseChatPlanReply("$plan\n$PLAN_COMPLETE_MARKER\n$PLAN_COMPLETE_MARKER").status)
        val fence=96.toChar().toString().repeat(3)
        assertEquals(ChatPlanStatus.Pending,parseChatPlanReply("$fence\n$PLAN_COMPLETE_MARKER").status)
        val question="""ASTRA_QUESTION {"question":"Which target?","options":["Android","Web"]}"""
        val pending=parseChatPlanReply("$question\n$PLAN_COMPLETE_MARKER")
        assertEquals(ChatPlanStatus.Pending,pending.status);assertEquals(question,pending.text)
        assertNull(ChatQuestionProtocol.parse(plan))
        assertEquals(plan,visibleChatPlanStream("$plan\nASTRA_PLAN_COM"))
        assertEquals(plan,visibleChatPlanStream("$plan\n$PLAN_COMPLETE_MARKER"))
        assertEquals(ChatPlanStatus.Retained,parseChatPlanReply("The interface remains unchanged.\n$PLAN_RETAINED_MARKER",2).status)
        assertEquals(ChatPlanStatus.Pending,parseChatPlanReply("The interface remains unchanged.\n$PLAN_RETAINED_MARKER").status)

        val saved=row(2,AiConversationRole.ASSISTANT,plan).copy(activity=listOf(chatPlanReceipt(ChatPlanStatus.Complete)))
        val retained=row(4,AiConversationRole.ASSISTANT,"The interface remains unchanged.").copy(activity=listOf(chatPlanReceipt(ChatPlanStatus.Retained,saved.id)))
        assertEquals(saved,completedChatPlan(listOf(saved),"chat"))
        assertEquals(saved,completedChatPlan(listOf(saved,retained),"chat"))
        assertNull(completedChatPlan(listOf(saved,retained),"other"))
        assertNull(completedChatPlan(listOf(retained),"chat"))
        assertNull(completedChatPlan(listOf(saved.copy(inherited=true)),"chat"))
        assertNull(completedChatPlan(listOf(saved,row(5,AiConversationRole.ASSISTANT,question).copy(
            activity=listOf(chatPlanReceipt(ChatPlanStatus.Pending)))),"chat"))
        val pointer=requireNotNull(implementationPlanDraft(saved,true))
        assertTrue(pointer.contains("RECALL #2@0"))
        assertFalse(pointer.contains(plan))
        assertTrue(requireNotNull(implementationPlanDraft(saved,false)).contains(plan))
        assertTrue(chatPlanRequest("Why?",saved.id,true).contains("already complete"))
        assertTrue(chatPlanRequest("Why?",saved.id,true).contains("don't repeat planning"))
    }

    @Test fun actualReadOnlyToolTurnStopsAfterCompletedPlanAndKeepsPromptCompact()=runBlocking{
        val tools=toolsForTurn(ChatTool.entries.toSet(),planning=true)
        assertFalse(ChatTool.CREATE in tools);assertFalse(ChatTool.TERMINAL in tools)
        val task=chatPlanRequest("Plan a small Android project.")
        val received=mutableListOf<String>()
        var reads=0
        val host=ChatAccess(null,"project",{call->require(call.tool==ChatTool.READ);reads++;"Saved source fixture"}, {},recall={"retained"})
        val reply=toolTurn(task,tools,"Fixture",host,{_,_,_->error("Full fixture should not require review")},{},
            permissions=ChatPermissions(AccessLevel.FULL),resultScopeCurrent={true},askQuestions=true){prompt->
            received+=prompt
            if(received.size==1)"""ASTRA_TOOL {"name":"READ","input":"Main.kt"}"""
            else "1. Keep Main.kt.\n2. Add tests.\n$PLAN_COMPLETE_MARKER"
        }
        assertEquals(2,received.size);assertEquals(1,reads)
        assertEquals(ChatPlanStatus.Complete,parseChatPlanReply(reply).status)
        assertTrue(received.all{contextUtf8(it)<4096})
        assertTrue(received.last().contains("Saved source fixture"))
        assertFalse(received.any{it.contains("Built-ins:")})
        assertTrue(received.first().contains("ASTRA_QUESTION"))
        assertTrue(received.none{it.contains("ASTRA_APPROACH")})
        println("Actual read-only tool turn app prompt bytes: "+received.joinToString{contextUtf8(it).toString()})
    }
}
