package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue

class McpSubscriptionsTest{
    private val filter=McpNoticeFilter(tools=true,uris=setOf("fixture://item"))
    private fun frame(method:String,id:String="sub",more:JSONObject=JSONObject()):String{
        return JSONObject().put("jsonrpc","2.0").put("method",method).put("params",JSONObject(more.toString()).put("_meta",JSONObject().put("io.modelcontextprotocol/subscriptionId",id))).toString()
    }
    @Test fun subscriptionAckCorrelationAndUnrequestedEvents(){
        val ack=frame("notifications/subscriptions/acknowledged",more=JSONObject().put("notifications",filter.encode()))
        val change=frame("notifications/resources/updated",more=JSONObject().put("uri","fixture://item"))
        val receipt=parseMcpSubscriptionSse(sequenceOf("data: "+ack,"","data: "+change,""),"sub",filter)
        assertEquals("fixture://item",receipt.notice?.uri);assertTrue(receipt.clientStopped)
        assertTrue(runCatching{parseMcpSubscriptionSse(sequenceOf("data: "+change,""),"sub",filter)}.isFailure)
        assertTrue(runCatching{parseMcpSubscriptionSse(sequenceOf("data: "+ack,"","data: "+frame("notifications/prompts/list_changed"),""),"sub",filter)}.isFailure)
        assertTrue(runCatching{parseMcpSubscriptionSse(sequenceOf("data: "+ack,"","data: "+frame("notifications/tools/list_changed","wrong"),""),"sub",filter)}.isFailure)
        assertTrue(runCatching{parseMcpSubscriptionSse(sequenceOf("data: "+ack,"","data: "+frame("notifications/resources/updated",more=JSONObject().put("uri","fixture://other")),""),"sub",filter)}.isFailure)
    }
    @Test fun scopedModernWireAndCatalogInvalidation()=runBlocking{
        val definition=JSONObject("""{"name":"demo","inputSchema":{"type":"object","properties":{}}}""")
        val rpc=McpWireTransport{wire->
            val method=JSONObject(requireNotNull(wire.payload)).getString("method")
            val result=JSONObject().put("resultType","complete")
            when(method){
                "server/discover"->result.put("supportedVersions",JSONArray(listOf(McpProtocol.MODERN.version))).put("capabilities",JSONObject().put("tools",JSONObject()))
                "tools/list"->result.put("tools",JSONArray().put(definition))
                else->error("Unexpected RPC")
            }
            McpWireResponse(200,null,JSONObject().put("jsonrpc","2.0").put("id",wire.id).put("result",result))
        }
        val runtime=McpWorkspaceRuntime()
        runtime.connect("https://example.org/mcp",McpProtocol.MODERN,"",rpc)
        runtime.select("demo",true)
        val client=requireNotNull(runtime.connection)
        val requested=McpNoticeFilter(tools=true)
        val receipt=runtime.listen(client,requested,McpSubscriptionTransport{wire,expect->
            assertEquals("subscriptions/listen",wire.headers["Mcp-Method"])
            assertEquals(requested,expect)
            val params=JSONObject(requireNotNull(wire.payload)).getJSONObject("params")
            assertEquals(requested,McpNoticeFilter.decode(params.getJSONObject("notifications")))
            val ack=frame("notifications/subscriptions/acknowledged",requireNotNull(wire.id),JSONObject().put("notifications",expect.encode()))
            val event=frame("notifications/tools/list_changed",requireNotNull(wire.id))
            parseMcpSubscriptionSse(sequenceOf("data: "+ack,"","data: "+event,""),requireNotNull(wire.id),expect)
        })
        assertEquals("notifications/tools/list_changed",receipt.notice?.method)
        assertTrue(runtime.tools.isEmpty());assertTrue(runtime.selected.isEmpty())
        runtime.refresh()
        assertEquals("demo",runtime.tools.single().name)
        assertTrue(runtime.selected.isEmpty())
    }
    @Test fun actualModernStdioSubscriptionCancelsAndDoesNotPoisonNextRpc()=runBlocking{
        assumeTrue(java.io.File("/usr/bin/python3").canExecute())
        val script="""
import sys,json
sub=None
def send(x): print(json.dumps(x),flush=True)
for line in sys.stdin:
 m=json.loads(line);method=m['method'];i=m.get('id')
 if method=='server/discover':
  send({'jsonrpc':'2.0','id':i,'result':{'resultType':'complete','supportedVersions':['2026-07-28'],'capabilities':{'tools':{}}}})
 elif method=='subscriptions/listen':
  sub=i;meta={'io.modelcontextprotocol/subscriptionId':i}
  send({'jsonrpc':'2.0','method':'notifications/subscriptions/acknowledged','params':{'_meta':meta,'notifications':{'toolsListChanged':True}}})
  send({'jsonrpc':'2.0','method':'notifications/tools/list_changed','params':{'_meta':meta}})
 elif method=='notifications/cancelled':
  assert m['params']['requestId']==sub
  send({'jsonrpc':'2.0','id':sub,'result':{'resultType':'complete','_meta':{'io.modelcontextprotocol/subscriptionId':sub}}})
 elif method=='tools/list':
  send({'jsonrpc':'2.0','id':i,'result':{'resultType':'complete','tools':[]}})
 else: raise RuntimeError(method)
        """.trimIndent()
        val process=ProcessBuilder("/usr/bin/python3","-u","-c",script).start()
        val transport=LocalMcpStdioTransport(process)
        try{
            val client=McpConnection.connectLocal("Fixture",transport,McpProtocol.MODERN)
            val result=client.listen(McpNoticeFilter(tools=true))
            assertEquals("notifications/tools/list_changed",result.notice?.method)
            assertTrue(result.clientStopped)
            assertTrue(client.list("tools/list","tools").isEmpty())
            client.closeSession()
        }finally{transport.close()}
    }
    @Test fun templatesAndCompletionAreBounded(){
        val template=parseMcpTemplate(JSONObject("""{"uriTemplate":"fixture://items/{name}","name":"Items"}"""))
        assertEquals("fixture://items/a%2Fb%20c",template.expand(mapOf("name" to "a/b c")))
        assertTrue(runCatching{template.expand(mapOf("other" to "x"))}.isFailure)
        assertTrue(runCatching{parseMcpTemplate(JSONObject("""{"uriTemplate":"fixture://{+path}"}"""))}.isFailure)
        val result=parseMcpCompletion(JSONObject("""{"completion":{"values":["alpha","beta"],"total":3,"hasMore":true}}"""))
        assertEquals(listOf("alpha","beta"),result.values);assertTrue(result.hasMore)
        assertTrue(runCatching{parseMcpCompletion(JSONObject("""{"completion":{"values":[1]}}"""))}.isFailure)
    }
    @Test fun completionAndResourceTemplateListingUseExactWireParameters()=runBlocking{
        val wireTransport=McpWireTransport{wire->
            val body=JSONObject(requireNotNull(wire.payload));val params=body.getJSONObject("params")
            val result=JSONObject().put("resultType","complete")
            when(body.getString("method")){
                "server/discover"->result.put("supportedVersions",JSONArray(listOf(McpProtocol.MODERN.version))).put("capabilities",JSONObject().put("resources",JSONObject()).put("completions",JSONObject()))
                "resources/templates/list"->result.put("resourceTemplates",JSONArray().put(JSONObject().put("uriTemplate","fixture://{name}")))
                "completion/complete"->{
                    assertEquals("completion/complete",wire.headers["Mcp-Method"])
                    assertEquals("ref/resource",params.getJSONObject("ref").getString("type"))
                    assertEquals("fixture://{name}",params.getJSONObject("ref").getString("uri"))
                    assertEquals("name",params.getJSONObject("argument").getString("name"))
                    assertEquals("al",params.getJSONObject("argument").getString("value"))
                    assertEquals("context",params.getJSONObject("context").getJSONObject("arguments").getString("other"))
                    result.put("completion",JSONObject().put("values",JSONArray(listOf("alpha"))))
                }
                else->error("Unexpected operation.")
            }
            McpWireResponse(200,null,JSONObject().put("jsonrpc","2.0").put("id",wire.id).put("result",result))
        }
        val client=McpConnection.connect("https://example.org/mcp",McpProtocol.MODERN,transport=wireTransport)
        assertEquals("fixture://{name}",client.list("resources/templates/list","resourceTemplates").single().getString("uriTemplate"))
        assertEquals(listOf("alpha"),client.complete("ref/resource","fixture://{name}","name","al",mapOf("other" to "context")).values)
    }
}
