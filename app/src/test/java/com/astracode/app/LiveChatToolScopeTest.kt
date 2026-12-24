package com.astracode.app

import com.astracode.connectors.MessageActivity
import com.astracode.connectors.ToolPolicyDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LiveChatToolScopeTest {
    @Test fun noRecallStillChecksLiveScopeAfterProviderResponse()=runBlocking{
        var allowed=true
        var calls=0
        var approvals=0
        var requests=0
        val blocked=mutableListOf<MessageActivity>()
        val host=ChatAccess(null,"project",{calls++;"never disclose"},{})
        val result=toolTurn("Read a source file",setOf(ChatTool.READ),"Test",host,
            {_,_,_->approvals++;true},{},permissions=ChatPermissions(AccessLevel.FULL),
            recordPolicy={blocked+=it},resultScopeCurrent={allowed}){
            requests++;allowed=false
            """ASTRA_TOOL {"name":"READ","input":"Main.kt"}"""
        }
        assertEquals(1,requests);assertEquals(0,calls);assertEquals(0,approvals)
        assertTrue(result.contains("scope changed"))
        assertEquals(ToolPolicyDecision.OutsideScope,blocked.single().policyDecision)
    }

    @Test fun approvalCannotAuthorizeAnActionAfterLivePermissionsChange()=runBlocking{
        var allowed=true
        var calls=0
        var checkpoints=0
        var approvals=0
        val blocked=mutableListOf<MessageActivity>()
        val host=ChatAccess(null,"project",{calls++;"created"},{},checkpoint={_,_->checkpoints++})
        val result=toolTurn("Create a file",setOf(ChatTool.CREATE),"Test",host,
            {_,_,_->approvals++;allowed=false;true},{},recordPolicy={blocked+=it},resultScopeCurrent={allowed}){
            """ASTRA_TOOL {"name":"CREATE","input":"Main.kt","replacement":"val demo = true"}"""
        }
        assertEquals(1,approvals);assertEquals(0,calls);assertEquals(0,checkpoints)
        assertTrue(result.contains("scope changed"))
        assertEquals(ToolPolicyDecision.OutsideScope,blocked.single().policyDecision)
    }

    @Test fun revokedBetweenCheckpointAndDispatchDoesNotWrite()=runBlocking{
        var allowed=true
        var calls=0
        var checkpoints=0
        val host=ChatAccess(null,"project",{calls++;"created"},{},
            checkpoint={_,_->checkpoints++;allowed=false})
        val result=toolTurn("Create a file",setOf(ChatTool.CREATE),"Test",host,
            {_,_,_->error("full access should not prompt")},{},permissions=ChatPermissions(AccessLevel.FULL),
            resultScopeCurrent={allowed}){
            """ASTRA_TOOL {"name":"CREATE","input":"Main.kt","replacement":"val demo = true"}"""
        }
        assertEquals(1,checkpoints);assertEquals(0,calls);assertTrue(result.contains("scope changed"))
    }

    @Test fun nestedDelegationCannotReadWithRevokedUnderlyingScope()=runBlocking{
        var allowed=true
        var calls=0
        var requests=0
        var approvals=0
        val blocked=mutableListOf<MessageActivity>()
        val host=ChatAccess(null,"project",{calls++;"not permitted source"},{})
        val result=toolTurn("Delegate read",setOf(ChatTool.DELEGATE,ChatTool.READ),"Test",host,
            {_,_,_->approvals++;true},{},permissions=ChatPermissions(AccessLevel.FULL),
            recordPolicy={blocked+=it},resultScopeCurrent={it!=ChatTool.READ||allowed}){
            when(++requests){
                1->"""ASTRA_TOOL {"name":"DELEGATE","input":"Reader","replacement":"Inspect Main.kt"}"""
                2->{assertTrue(it.contains("specialist"));allowed=false
                    """ASTRA_TOOL {"name":"READ","input":"Main.kt"}"""}
                else->error("No request after specialist scope is revoked")
            }
        }
        assertEquals(2,requests);assertEquals(0,calls);assertEquals(0,approvals)
        assertTrue(result.contains("scope changed"))
        assertEquals(ToolPolicyDecision.OutsideScope,blocked.single().policyDecision)
    }

    @Test fun nestedRecipeCannotRunCommandAfterApprovalRevokesUnderlyingScope()=runBlocking{
        var permitted=true
        var commands=0
        var approvals=0
        val host=ChatAccess(null,"project",{commands++;"Exit 0\nnever execute"},{})
        val result=toolTurn("Run terminal recipe",setOf(ChatTool.AGENT,ChatTool.TERMINAL),"Test",host,
            {_,_,_->approvals++;permitted=false;true},{},resultScopeCurrent={it!=ChatTool.TERMINAL||permitted}){
            """ASTRA_TOOL {"name":"AGENT","input":"Terminal","replacement":"printf fixture"}"""
        }
        assertEquals(1,approvals);assertEquals(0,commands)
        assertTrue(result.contains("scope changed"))
    }

    @Test fun resultCannotBeForwardedAfterScopeChangesDuringOperation()=runBlocking{
        var allowed=true
        var requests=0
        var calls=0
        val host=ChatAccess(null,"project",{calls++;allowed=false;"private response fixture"},{})
        val result=toolTurn("Read file",setOf(ChatTool.READ),"Test",host,
            {_,_,_->true},{},permissions=ChatPermissions(AccessLevel.FULL),resultScopeCurrent={allowed}){
            requests++
            assertFalse(it.contains("private response fixture"))
            """ASTRA_TOOL {"name":"READ","input":"Main.kt"}"""
        }
        assertEquals(1,requests);assertEquals(1,calls);assertTrue(result.contains("scope changed"))
        assertFalse(result.contains("private response fixture"))
    }

    @Test fun cancelledScopeEvaluationPropagatesInsteadOfBecomingAFalseDenial()=runBlocking{
        val host=ChatAccess(null,"project",{error("Not dispatched")},{})
        var cancelled=false
        try{
            toolTurn("Read file",setOf(ChatTool.READ),"Test",host,{_,_,_->true},{},resultScopeCurrent={
                throw CancellationException("test cancellation")
            }){"""ASTRA_TOOL {"name":"READ","input":"Main.kt"}"""}
        }catch(_:CancellationException){cancelled=true}
        assertTrue(cancelled)
        cancelled=false
        val ledger=TurnToolResults(setOf(ChatTool.READ,ChatTool.RECALL)){throw CancellationException("test cancellation")}
        try{
            ledger.add(1,ToolCall(ChatTool.READ,"Main.kt"),ToolOutcome("sample",capture=captureToolResult("sample")))
        }catch(_:CancellationException){cancelled=true}
        assertTrue(cancelled)
    }
}
