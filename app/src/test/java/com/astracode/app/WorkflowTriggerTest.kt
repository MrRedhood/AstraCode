package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class WorkflowTriggerTest{
    @Test fun oneTimeTimerAndSourceChangeRequireActualEvent(){
        val timer=WorkflowTriggerDraft(LocalWorkflowTrigger.TIMER,5)
        assertEquals(timer,WorkflowTriggerDraft.decode(timer.encode()))
        assertFalse(workflowTriggerObserved(timer,4999,null,null))
        assertTrue(workflowTriggerObserved(timer,5000,null,null))
        val source=WorkflowTriggerDraft(LocalWorkflowTrigger.SOURCE_CHANGE,30)
        assertFalse(workflowTriggerObserved(source,1000,"old","old"))
        assertTrue(workflowTriggerObserved(source,1000,"old","new"))
        assertFalse(workflowTriggerObserved(source,30001,"old","new"))
        assertFalse(workflowTriggerObserved(WorkflowTriggerDraft(),1000,"old","new"))
    }
    @Test fun triggerIdentityPinsGraphAgentSkillAndForcesConfirm(){
        val nodes=listOf(FlowNode("Navigator","",emptySet(),false))
        val identity=ArmedWorkflowIdentity(contentId(flowText(nodes).toByteArray()),mapOf("Navigator" to "a"),"s")
        assertTrue(identity.matches(nodes,mapOf("Navigator" to "a"),"s"))
        assertFalse(identity.matches(nodes,mapOf("Navigator" to "b"),"s"))
        assertFalse(identity.matches(nodes,mapOf("Navigator" to "a"),"changed"))
        assertTrue(triggeredWorkflowNodes(nodes).single().confirm)
        assertFalse(nodes.single().confirm)
    }
}
