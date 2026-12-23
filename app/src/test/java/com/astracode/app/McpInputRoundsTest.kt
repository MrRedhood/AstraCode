package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class McpInputRoundsTest{
    private val tool=parseMcpTool(JSONObject("""{"name":"demo","inputSchema":{"type":"object","properties":{"count":{"type":"integer"}},"required":["count"],"additionalProperties":false}}"""))
    private fun form(key:String="name",type:String="string")=JSONObject("""{"method":"elicitation/create","params":{"mode":"form","message":"Provide the display label","requestedSchema":{"type":"object","properties":{"$key":{"type":"$type"}},"required":["$key"]}}}""")
    @Test fun modernRoundRequiresReviewedExactInputAndChangesRequestId()=runBlocking {
        var first:String?=null;var calls=0
        val transport=McpWireTransport{wire->
            val body=JSONObject(requireNotNull(wire.payload));val params=body.getJSONObject("params")
            assertTrue(params.getJSONObject("_meta").getJSONObject("io.modelcontextprotocol/clientCapabilities").getJSONObject("elicitation").has("form"))
            val result=when(body.getString("method")){
                "server/discover"->JSONObject().put("resultType","complete").put("supportedVersions",JSONArray(listOf("2026-07-28"))).put("capabilities",JSONObject().put("tools",JSONObject()))
                "tools/call"->{
                    calls++
                    assertEquals("demo",params.getString("name"))
                    assertEquals(3,params.getJSONObject("arguments").getInt("count"))
                    if(calls==1){
                        first=wire.id;assertFalse(params.has("inputResponses"))
                        JSONObject().put("resultType","input_required").put("inputRequests",JSONObject().put("label",form())).put("requestState","opaque/server-state")
                    }else{
                        assertNotEquals(first,wire.id)
                        assertEquals("opaque/server-state",params.getString("requestState"))
                        val exact=params.getJSONObject("inputResponses").getJSONObject("label")
                        assertEquals("accept",exact.getString("action"));assertEquals("hello",exact.getJSONObject("content").getString("name"))
                        JSONObject().put("resultType","complete").put("content",JSONArray().put(JSONObject().put("type","text").put("text","Completed")))
                    }
                }
                else->error("Unexpected method")
            }
            McpWireResponse(200,null,JSONObject().put("jsonrpc","2.0").put("id",wire.id).put("result",result))
        }
        val client=McpConnection.connect("https://example.org/mcp",McpProtocol.MODERN,transport=transport)
        val input=runCatching{client.callTool(tool,"""{"count":3}""")}.exceptionOrNull() as McpInputRequired
        assertEquals(1,calls)
        assertTrue(runCatching{client.continueRound(input.round,mapOf("label" to ("accept" to """{"name":1}""")))}.isFailure)
        assertTrue(runCatching{client.continueRound(input.round,mapOf("label" to ("accept" to """{"name":"hello","other":"unexpected"}""")))}.isFailure)
        assertEquals(1,calls)
        val result=client.continueRound(input.round,mapOf("label" to ("accept" to """{"name":"hello"}""")))
        assertTrue(mcpToolTextResult(tool,result).ok);assertEquals(2,calls)
        assertTrue(runCatching{client.continueRound(input.round,mapOf("label" to ("accept" to """{"name":"hello"}""")))}.isFailure)
        assertEquals(2,calls)
    }
    @Test fun secretFormsUnknownRequestsAndMalformedAnswersAreBlocked(){
        assertTrue(runCatching{parseMcpForm("bad",form("password"))}.isFailure)
        assertTrue(runCatching{parseMcpForm("bad",JSONObject().put("method","sampling/createMessage"))}.isFailure)
        val request=parseMcpRound("id","tools/call","{}",emptyMap(),JSONObject().put("inputRequests",JSONObject().put("label",form())),1)
        assertEquals("decline",request.responses(mapOf("label" to ("decline" to ""))).getJSONObject("label").getString("action"))
        assertFalse(request.responses(mapOf("label" to ("decline" to ""))).getJSONObject("label").has("content"))
        assertTrue(runCatching{request.responses(mapOf("label" to ("cancel" to "data")))}.isFailure)
        assertTrue(runCatching{request.responses(emptyMap())}.isFailure)
        assertTrue(runCatching{parseMcpRound("id","tools/list","{}",emptyMap(),JSONObject().put("requestState","x"),1)}.isFailure)
    }
}
