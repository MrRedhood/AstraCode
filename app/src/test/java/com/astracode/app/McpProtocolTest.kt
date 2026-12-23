package com.astracode.app

import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class McpProtocolTest {
    private val descriptor=JSONObject("""{"name":"weather","description":"Weather lookup","inputSchema":{"type":"object","additionalProperties":false,"required":["location"],"properties":{"location":{"type":"string","x-mcp-header":"Region"}}}}""")
    @Test fun modernDiscoveryPaginationAndActualRequestMetadata()=runBlocking {
        val requests=mutableListOf<McpWireRequest>()
        val transport=McpWireTransport { wire ->
            requests+=wire
            val body=JSONObject(requireNotNull(wire.payload));val method=body.getString("method");val params=body.getJSONObject("params")
            assertEquals("2026-07-28",wire.headers["MCP-Protocol-Version"])
            assertEquals(method,wire.headers["Mcp-Method"])
            assertEquals("2026-07-28",params.getJSONObject("_meta").getString("io.modelcontextprotocol/protocolVersion"))
            assertEquals("Bearer test-session",wire.headers["Authorization"])
            val result=JSONObject().put("resultType","complete")
            when(method) {
                "server/discover"->result.put("supportedVersions",JSONArray(listOf("2026-07-28")))
                    .put("capabilities",JSONObject().put("tools",JSONObject()))
                "tools/list"->if(params.has("cursor"))result.put("tools",JSONArray().put(descriptor))
                    else result.put("tools",JSONArray()).put("nextCursor","next")
                "tools/call"->{
                    assertEquals("weather",wire.headers["Mcp-Name"])
                    assertEquals(mcpHeaderValue("日本"),wire.headers["Mcp-Param-Region"])
                    assertEquals("日本",params.getJSONObject("arguments").getString("location"))
                    result.put("content",JSONArray().put(JSONObject().put("type","text").put("text","Clear")))
                }
                else->error("Unexpected operation")
            }
            McpWireResponse(200,null,JSONObject().put("jsonrpc","2.0").put("id",wire.id).put("result",result))
        }
        val client=McpConnection.connect("https://example.org/mcp",McpProtocol.MODERN,"test-session",transport)
        val tool=parseMcpTool(client.list("tools/list","tools").single())
        val result=client.callTool(tool,"""{"location":"日本"}""")
        assertTrue(result.ok)
        assertTrue(result.text.contains("Clear"))
        assertEquals(4,requests.size)
    }

    @Test fun legacySessionHandshakeAndNoUnrequestedClientCapabilities()=runBlocking {
        val requests=mutableListOf<McpWireRequest>()
        val transport=McpWireTransport { wire ->
            requests+=wire
            val body=JSONObject(requireNotNull(wire.payload))
            when(body.getString("method")) {
                "initialize"->McpWireResponse(200,"session-fixture",JSONObject().put("jsonrpc","2.0").put("id",wire.id)
                    .put("result",JSONObject().put("protocolVersion","2025-06-18").put("capabilities",JSONObject().put("tools",JSONObject()))))
                "notifications/initialized"->{
                    assertNull(wire.id);assertEquals("session-fixture",wire.headers["Mcp-Session-Id"]);McpWireResponse(202,null,null)
                }
                "tools/list"->{
                    assertEquals("session-fixture",wire.headers["Mcp-Session-Id"])
                    assertEquals("2025-06-18",wire.headers["MCP-Protocol-Version"])
                    assertNull(wire.headers["Mcp-Method"])
                    McpWireResponse(200,null,JSONObject().put("jsonrpc","2.0").put("id",wire.id).put("result",JSONObject().put("tools",JSONArray())))
                }
                else->error("Unexpected operation")
            }
        }
        val client=McpConnection.connect("https://example.org/mcp",McpProtocol.LEGACY,transport=transport)
        assertEquals("2025-06-18",client.version)
        assertTrue(client.list("tools/list","tools").isEmpty())
        assertEquals(3,requests.size)
    }

    @Test fun streamRefusesOtherIdsServerRequestsAndUnsafeEndpoints() {
        val response="""{"jsonrpc":"2.0","id":"a","result":{"resultType":"complete"}}"""
        assertEquals("a",mcpSseResult(sequenceOf(":keepalive","data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}","","data: $response",""),"a").getString("id"))
        assertTrue(runCatching{mcpSseResult(sequenceOf("data: $response",""),"different")}.isFailure)
        assertTrue(runCatching{mcpSseResult(sequenceOf("data: {\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"sampling/createMessage\"}",""),"a")}.isFailure)
        for(url in listOf("http://example.org/mcp","https://127.0.0.1/mcp","https://example.org/mcp?token=secret","https://u:p@example.org/mcp"))
            assertTrue(runCatching{mcpEndpoint(url)}.isFailure)
    }
}
