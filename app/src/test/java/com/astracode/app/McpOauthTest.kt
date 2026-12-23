package com.astracode.app

import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class McpOauthTest{
    private val resource=mcpEndpoint("https://example.org/mcp")
    private val issuer=mcpEndpoint("https://login.example.org/tenant")
    @Test fun metadataBindsExactResourceIssuerAndPublicClient(){
        val protected=parseMcpProtectedResource("""{"resource":"https://example.org/mcp","authorization_servers":["https://login.example.org/tenant"],"scopes_supported":["tools:read","offline_access"]}""",resource)
        assertEquals(listOf(issuer),protected.issuers);assertEquals(setOf("tools:read"),protected.scopes)
        assertEquals("https://example.org/.well-known/oauth-protected-resource/mcp",mcpResourceMetadataUrl(resource).toString())
        assertEquals("https://login.example.org/.well-known/oauth-authorization-server/tenant",mcpIssuerMetadataUrl(issuer).toString())
        assertTrue(runCatching{parseMcpProtectedResource("""{"resource":"https://evil.example/mcp","authorization_servers":["https://login.example.org/tenant"]}""",resource)}.isFailure)
        val metadata="""{"issuer":"https://login.example.org/tenant","authorization_endpoint":"https://login.example.org/authorize","token_endpoint":"https://login.example.org/token","code_challenge_methods_supported":["S256"],"response_types_supported":["code"],"token_endpoint_auth_methods_supported":["none"],"authorization_response_iss_parameter_supported":true}"""
        assertTrue(parseMcpOauthIssuer(metadata,issuer).issuerInCallback)
        assertTrue(runCatching{parseMcpOauthIssuer(metadata.replace("S256","plain"),issuer)}.isFailure)
        assertTrue(runCatching{parseMcpOauthIssuer(metadata.replace("https://login.example.org/token","http://127.0.0.1/token"),issuer)}.isFailure)
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",mcpOauthChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }
    @Test fun realLoopbackRejectsWrongStateBeforeMatchingCallback(){
        val meta=McpOauthIssuer(issuer,mcpEndpoint("https://login.example.org/authorize"),mcpEndpoint("https://login.example.org/token"),true)
        val loop=McpOauthLoopback()
        val req=loop.request(meta,resource,"public-client",setOf("tools:read"))
        val executor=Executors.newSingleThreadExecutor()
        try{
            val auth=req.authorizationUrl()
            assertEquals(resource.toString(),auth.queryParameter("resource"));assertEquals("S256",auth.queryParameter("code_challenge_method"))
            assertNull(auth.queryParameter("code_verifier"))
            val future=executor.submit(Callable{loop.await(req,10)})
            fun callback(state:String):String{
                val url=req.redirect.newBuilder().addQueryParameter("state",state).addQueryParameter("iss",issuer.toString()).addQueryParameter("code","fixture-code").build()
                return Socket("127.0.0.1",req.redirect.port).use{socket->
                    socket.soTimeout=3000
                    socket.getOutputStream().write(("GET "+url.encodedPath+"?"+url.encodedQuery+" HTTP/1.1\r\nHost: 127.0.0.1:"+req.redirect.port+"\r\nConnection: close\r\n\r\n").toByteArray())
                    socket.getInputStream().bufferedReader().readText()
                }
            }
            assertTrue(callback("wrong").startsWith("HTTP/1.1 400"))
            assertTrue(callback(req.state).startsWith("HTTP/1.1 200"))
            val code=future.get(5,TimeUnit.SECONDS);assertEquals("fixture-code",code)
            val form=req.tokenForm(code)
            val fields=(0 until form.size).associate{form.name(it) to form.value(it)}
            assertEquals(req.verifier,fields["code_verifier"]);assertEquals(resource.toString(),fields["resource"]);assertNull(fields["client_secret"])
            assertEquals("fixture-token",parseMcpOauthToken("""{"access_token":"fixture-token","token_type":"Bearer","scope":"tools:read"}""",setOf("tools:read")))
            assertTrue(runCatching{parseMcpOauthToken("""{"access_token":"fixture-token","token_type":"Bearer","scope":"admin"}""",setOf("tools:read"))}.isFailure)
        }finally{loop.close();executor.shutdownNow()}
    }
}
