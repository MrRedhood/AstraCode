package com.astracode.app

import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LocalMcpServerTest {
    private val modernHeaders=mapOf("mcp-protocol-version" to "2026-07-28","mcp-method" to "tools/call","mcp-name" to "astra_read_source")
    @Test fun strictSelectedSourceToolsDoNotExposeOtherPathsOrMutations() {
        val protocol=McpLocalProtocol(mapOf("src/A.kt" to "one\ntwo"))
        fun request(path:String)=JSONObject().put("jsonrpc","2.0").put("id","fixture").put("method","tools/call")
            .put("params",JSONObject().put("_meta",JSONObject().put("io.modelcontextprotocol/protocolVersion","2026-07-28"))
                .put("name","astra_read_source").put("arguments",JSONObject().put("path",path))).toString()
        val read=protocol.handle(request("src/A.kt"),modernHeaders)
        assertTrue(JSONObject(read.body).getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text").contains("two"))
        assertTrue(JSONObject(protocol.handle(request("src/B.kt"),modernHeaders).body).has("error"))
        assertTrue(JSONObject(protocol.handle(request("src/A.kt"),modernHeaders+("mcp-name" to "wrong")).body).has("error"))
    }
    @Test fun realLoopbackHttpRejectsUnauthorizedBearerAndForeignOriginThenServesModernDiscovery() {
        val local=McpLocalServer(mapOf("A.kt" to "fixture"))
        val executor=Executors.newSingleThreadExecutor()
        val future=executor.submit{local.serve(10)}
        fun post(bearer:String,origin:String?=null):String {
            val body="""{"jsonrpc":"2.0","id":"d1","method":"server/discover","params":{"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28"}}}"""
            Socket("127.0.0.1",local.port).use { conn->
                conn.soTimeout=5000
                val headers="POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:"+local.port+"\r\nAuthorization: Bearer "+bearer+
                    "\r\nContent-Type: application/json\r\nAccept: application/json, text/event-stream\r\nMCP-Protocol-Version: 2026-07-28\r\nMcp-Method: server/discover\r\n"+
                    (origin?.let{"Origin: "+it+"\r\n"}?:"")+"Content-Length: "+body.toByteArray().size+"\r\n\r\n"
                conn.getOutputStream().write((headers+body).toByteArray());conn.getOutputStream().flush()
                return conn.getInputStream().bufferedReader().readText()
            }
        }
        try {
            assertTrue(post("wrong").startsWith("HTTP/1.1 401"))
            assertTrue(post(local.bearer,"https://evil.example").startsWith("HTTP/1.1 403"))
            val ok=post(local.bearer)
            assertTrue(ok.startsWith("HTTP/1.1 200"))
            assertTrue(ok.contains("supportedVersions"))
        }finally{local.close();future.get(5,TimeUnit.SECONDS);executor.shutdownNow()}
    }
    @Test fun legacyInitializesThenAllowsToolCatalogOnly() {
        val protocol=McpLocalProtocol(mapOf("A.kt" to "fixture"))
        val reply=protocol.handle("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}""",emptyMap())
        assertTrue(JSONObject(reply.body).has("result"))
        val headers=mapOf("mcp-protocol-version" to "2025-11-25")
        assertEquals(202,protocol.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}""",headers).status)
        assertTrue(JSONObject(protocol.handle("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""",headers).body).getJSONObject("result").has("tools"))
        assertTrue(JSONObject(protocol.handle("""{"jsonrpc":"2.0","id":3,"method":"terminal/execute"}""",headers).body).has("error"))
    }
}
