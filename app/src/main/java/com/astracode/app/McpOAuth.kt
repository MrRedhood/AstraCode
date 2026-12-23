package com.astracode.app

import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

private val oauthRandom=SecureRandom()
private fun randomOauthText()=Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(oauthRandom::nextBytes))
internal fun mcpOauthChallenge(verifier:String)=Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
internal data class McpProtectedResource(val resource:HttpUrl,val issuers:List<HttpUrl>,val scopes:Set<String>)
internal fun mcpResourceMetadataUrl(resource:HttpUrl):HttpUrl=resource.newBuilder().encodedPath("/.well-known/oauth-protected-resource"+resource.encodedPath.takeUnless{it=="/"}.orEmpty()).build()
private fun oauthScope(s:String)=s.length in 1..100 && s.matches(Regex("[A-Za-z0-9_:.@/-]+")) && s!="offline_access"
internal fun parseMcpProtectedResource(raw:String,expected:HttpUrl):McpProtectedResource{
    require(raw.length<=65536 && ContractJson(raw).parse() is Map<*,*>)
    val json=JSONObject(raw);require(mcpEndpoint(json.getString("resource"))==expected){"Protected resource mismatch."}
    val array=json.getJSONArray("authorization_servers");require(array.length() in 1..5)
    val issuers=(0 until array.length()).map{mcpEndpoint(array.getString(it))}
    require(issuers.distinct()==issuers)
    val scopes=json.optJSONArray("scopes_supported")
    require((scopes?.length()?:0)<=100)
    val supported=if(scopes==null)emptySet() else (0 until scopes.length()).map{scopes.getString(it)}.filter(::oauthScope).toSet()
    return McpProtectedResource(expected,issuers,supported)
}
internal fun mcpIssuerMetadataUrl(issuer:HttpUrl):HttpUrl=issuer.newBuilder().encodedPath("/.well-known/oauth-authorization-server"+issuer.encodedPath.takeUnless{it=="/"}.orEmpty()).build()
internal data class McpOauthIssuer(val issuer:HttpUrl,val authorization:HttpUrl,val token:HttpUrl,val issuerInCallback:Boolean)
internal fun parseMcpOauthIssuer(raw:String,expected:HttpUrl):McpOauthIssuer{
    require(raw.length<=65536 && ContractJson(raw).parse() is Map<*,*>)
    val json=JSONObject(raw)
    require(mcpEndpoint(json.getString("issuer"))==expected){"Authorization issuer mismatch."}
    fun supports(field:String,value:String)=json.optJSONArray(field)?.let{array->(0 until array.length()).any{array.getString(it)==value}}==true
    require(supports("code_challenge_methods_supported","S256") && supports("response_types_supported","code") &&
        supports("token_endpoint_auth_methods_supported","none")){"Issuer must explicitly support PKCE S256 and public native client code exchange."}
    return McpOauthIssuer(expected,mcpEndpoint(json.getString("authorization_endpoint")),mcpEndpoint(json.getString("token_endpoint")),
        json.optBoolean("authorization_response_iss_parameter_supported",false))
}
private suspend fun mcpOauthHttp(request:Request):String{
    val call=webClient.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(30,TimeUnit.SECONDS).build().newCall(request)
    return cancellableProviderRequest(call::cancel){
        call.execute().use{response->
            require(response.isSuccessful){"OAuth endpoint returned HTTP "+response.code+"; no automatic retry."}
            val body=requireNotNull(response.body);val source=body.source()
            require(!source.request(65537L)){"OAuth response exceeds local bound."}
            val raw=source.readUtf8();require(ContractJson(raw).parse() is Map<*,*>)
            raw
        }
    }
}
internal suspend fun discoverMcpResource(resource:HttpUrl,metadata:HttpUrl):McpProtectedResource=
    parseMcpProtectedResource(mcpOauthHttp(Request.Builder().url(metadata).get().header("Accept","application/json").build()),resource)
internal suspend fun discoverMcpIssuer(issuer:HttpUrl):McpOauthIssuer=
    parseMcpOauthIssuer(mcpOauthHttp(Request.Builder().url(mcpIssuerMetadataUrl(issuer)).get().header("Accept","application/json").build()),issuer)
internal data class McpOauthRequest(val issuer:McpOauthIssuer,val resource:HttpUrl,val clientId:String,val scopes:Set<String>,val redirect:HttpUrl,val verifier:String,val state:String){
    init{
        require(clientId.length in 1..500 && clientId==cleaned(clientId) && clientId.none{it.isISOControl()||it.isWhitespace()})
        require(scopes.size<=20 && scopes.all(::oauthScope))
        require(redirect.scheme=="http"&&redirect.host=="127.0.0.1"&&redirect.encodedPath=="/astra-mcp-oauth"&&redirect.query==null)
        require(verifier.matches(Regex("[A-Za-z0-9_-]{43}"))&&state.matches(Regex("[A-Za-z0-9_-]{43}")))
    }
    fun authorizationUrl():HttpUrl=issuer.authorization.newBuilder().addQueryParameter("response_type","code").addQueryParameter("client_id",clientId)
        .addQueryParameter("redirect_uri",redirect.toString()).addQueryParameter("state",state).addQueryParameter("code_challenge",mcpOauthChallenge(verifier))
        .addQueryParameter("code_challenge_method","S256").addQueryParameter("resource",resource.toString()).apply{if(scopes.isNotEmpty())addQueryParameter("scope",scopes.joinToString(" "))}.build()
    fun tokenForm(code:String):FormBody{
        require(code.length in 1..3000 && code.none(Char::isISOControl))
        return FormBody.Builder().add("grant_type","authorization_code").add("client_id",clientId).add("code",code)
            .add("redirect_uri",redirect.toString()).add("code_verifier",verifier).add("resource",resource.toString()).build()
    }
}
internal fun mcpOauthCallbackCode(rawTarget:String,request:McpOauthRequest):String{
    require(rawTarget.length in 1..8192 && rawTarget.startsWith("/astra-mcp-oauth?") && rawTarget.none(Char::isISOControl))
    val url=("http://127.0.0.1:"+request.redirect.port+rawTarget).toHttpUrl()
    require(url.encodedPath==request.redirect.encodedPath && url.fragment==null && url.queryParameterValues("state").size==1)
    require(MessageDigest.isEqual(url.queryParameter("state").orEmpty().toByteArray(),request.state.toByteArray())){"OAuth callback state mismatch."}
    require(url.queryParameterValues("iss").size<=1)
    val returnedIssuer=url.queryParameter("iss")
    require((returnedIssuer==null&&!request.issuer.issuerInCallback)||(returnedIssuer!=null&&mcpEndpoint(returnedIssuer)==request.issuer.issuer)){"OAuth callback issuer mismatch."}
    require(url.queryParameter("error")==null){"Authorization was declined or failed."}
    require(url.queryParameterValues("code").size==1)
    return requireNotNull(url.queryParameter("code")).also{require(it.length in 1..3000&&it.none(Char::isISOControl))}
}
internal class McpOauthLoopback:Closeable{
    private val server=ServerSocket().apply{bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),4);soTimeout=500}
    val redirect=("http://127.0.0.1:"+server.localPort+"/astra-mcp-oauth").toHttpUrl()
    @Volatile private var active:java.net.Socket?=null
    fun request(issuer:McpOauthIssuer,resource:HttpUrl,clientId:String,scopes:Set<String>)=
        McpOauthRequest(issuer,resource,clientId,scopes,redirect,randomOauthText(),randomOauthText())
    fun await(request:McpOauthRequest,seconds:Int=120,checkActive:()->Unit={}):String{
        require(seconds in 1..180 && request.redirect==redirect)
        val deadline=System.nanoTime()+seconds*1_000_000_000L
        var attempts=0
        try{
            while(System.nanoTime()<deadline && attempts<12){
                checkActive()
                val peer=try{server.accept()}catch(_:SocketTimeoutException){continue}
                active=peer;attempts++
                peer.use{socket->
                    socket.soTimeout=3000
                    val input=socket.getInputStream();val out=socket.getOutputStream()
                    val bytes=java.io.ByteArrayOutputStream()
                    var end=0
                    try{
                        while(end<4){
                            val n=input.read();require(n>=0&&bytes.size()<8192);bytes.write(n)
                            end=when{end==0&&n==13->1;end==1&&n==10->2;end==2&&n==13->3;end==3&&n==10->4;n==13->1;else->0}
                        }
                        val lines=bytes.toString("US-ASCII").split("\r\n")
                        val requestLine=lines.first().split(' ');require(requestLine.size==3&&requestLine[0]=="GET"&&requestLine[2].startsWith("HTTP/1."))
                        val hosts=lines.filter{it.startsWith("Host:",true)};require(hosts.size==1&&hosts.single().substringAfter(':').trim()=="127.0.0.1:"+redirect.port)
                        val code=mcpOauthCallbackCode(requestLine[1],request)
                        val body="Authorization received. Return to AstraCode."
                        out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: "+body.length+"\r\n\r\n"+body).toByteArray());out.flush()
                        return code
                    }catch(_:Exception){
                        runCatching{out.write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray());out.flush()}
                    }
                }
                active=null
            }
            error("OAuth browser callback not verified before timeout.")
        }finally{close()}
    }
    override fun close(){runCatching{active?.close()};runCatching{server.close()}}
}
internal fun parseMcpOauthToken(raw:String,requested:Set<String>):String{
    require(raw.length<=65536 && ContractJson(raw).parse() is Map<*,*>)
    val json=JSONObject(raw);require(json.getString("token_type").equals("Bearer",true))
    val scope=json.optString("scope","").split(' ').filter{it.isNotBlank()}.toSet()
    require(scope.all(::oauthScope) && (requested.containsAll(scope))){"OAuth token scope exceeded request."}
    return json.getString("access_token").also{require(it.length in 1..4096&&it.all{ch->ch in '!'..'~'})}
}
internal suspend fun exchangeMcpOauthToken(request:McpOauthRequest,code:String):String=
    parseMcpOauthToken(mcpOauthHttp(Request.Builder().url(request.issuer.token).post(request.tokenForm(code)).header("Accept","application/json").build()),request.scopes)
