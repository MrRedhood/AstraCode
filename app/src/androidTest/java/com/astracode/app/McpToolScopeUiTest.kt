package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class McpToolScopeUiTest {
    @Test fun selectedRemoteToolRequiresWebScopeFreshExactApprovalAndUnchangedWorkspace()=runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val shelf=ExtensionShelf(context,UUID.randomUUID().toString())
        val other=ExtensionShelf(context,UUID.randomUUID().toString())
        var calls=0
        var approvals=0
        var changed=false
        val transport=McpWireTransport { wire ->
            val b=JSONObject(requireNotNull(wire.payload));val method=b.getString("method")
            val result=JSONObject().put("resultType","complete")
            when(method) {
                "server/discover"->result.put("supportedVersions",JSONArray(listOf("2026-07-28")))
                    .put("capabilities",JSONObject().put("tools",JSONObject()))
                "tools/list"->{
                    val raw=if(changed)"""{"name":"fixture","inputSchema":{"type":"object","properties":{"q":{"type":"string","maxLength":9}}}}"""
                        else """{"name":"fixture","inputSchema":{"type":"object","properties":{"q":{"type":"string","maxLength":50}}}}"""
                    result.put("tools",JSONArray().put(JSONObject(raw)))
                }
                "tools/call"->{calls++;result.put("content",JSONArray().put(JSONObject().put("type","text").put("text","actual fixture response")))}
                else->error("Unexpected remote call")
            }
            McpWireResponse(200,null,JSONObject().put("jsonrpc","2.0").put("id",wire.id).put("result",result))
        }
        var current=shelf.mcp
        val access=ChatAccess(null,"fixture",{error("No local action expected")},{},shelf=shelf,mcpRuntime={current})
        val allowed=setOf(ChatTool.AGENT,ChatTool.WEB,ChatTool.CATALOG)
        val call=ToolCall(ChatTool.AGENT,"mcp:fixture","""{"q":"approved"}""")
        fun session(enabled:Set<ChatTool>,approveAction:()->Boolean={true})=ToolSession(enabled,"Fixture model",access,
            {_,body,_ -> approvals++;assertTrue(body.contains("https://example.org/mcp"));assertTrue(body.contains("approved"));approveAction()},
            {},ChatPermissions(AccessLevel.FULL),{})
        try {
            shelf.mcp.connect("https://example.org/mcp",McpProtocol.MODERN,bearer="",transport=transport)
            assertFalse(requireNotNull(session(allowed).run(call)).ok)
            assertEquals(0,approvals);assertEquals(0,calls)
            shelf.mcp.select("fixture",true)
            assertTrue(shelf.mcp.catalog("mcp:fixture").contains("maxLength"))
            assertNull(other.mcp.snapshot("fixture",true))
            assertFalse(requireNotNull(session(setOf(ChatTool.AGENT)).run(call)).ok)
            assertEquals(0,approvals)
            assertNull(session(allowed){false}.run(call))
            assertEquals(1,approvals);assertEquals(0,calls)
            assertFalse(requireNotNull(session(allowed){current=other.mcp;true}.run(call)).ok)
            assertEquals(0,calls)
            current=shelf.mcp
            val result=requireNotNull(session(allowed).run(call))
            assertTrue(result.ok);assertTrue(result.text.contains("actual fixture response"))
            assertEquals(1,calls)
            assertFalse(requireNotNull(session(allowed){changed=true;true}.run(call)).ok)
            assertEquals(1,calls)
            assertNull(shelf.mcp.snapshot("fixture",true))
        } finally { shelf.mcp.disconnect();other.mcp.disconnect() }
    }
}
