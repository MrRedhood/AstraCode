package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.net.InetAddress

internal data class Operation(val method:String,val path:String,val title:String)

internal fun documentedOperations(raw:String):List<Operation> {
    require(raw.length<=524288)
    val spec=JSONObject(raw)
    require(spec.optString("openapi").startsWith("3.") || spec.optString("swagger")=="2.0") { "OpenAPI 3 or Swagger 2 JSON required" }
    val paths=spec.getJSONObject("paths")
    return buildList {
        for (path in paths.keys().asSequence().sorted()) {
            if (!path.startsWith('/') || path.startsWith("//") || path.any { it.isISOControl() || it in "\\?#" }) continue
            val item=paths.optJSONObject(path) ?: continue
            for (method in listOf("get","post","put","patch","delete")) {
                val op=item.optJSONObject(method) ?: continue
                add(Operation(method.uppercase(),path,cleaned(op.optString("summary").ifEmpty { op.optString("operationId") }).take(180)))
                if (size>=250) return@buildList
            }
        }
    }
}

// The API document is untrusted. It cannot choose a destination or supply an executable request.
internal fun apiEndpoint(origin:String,path:String):String {
    val root=httpsRoot(origin)
    require(path.startsWith('/') && !path.startsWith("//") && path.none { it.isISOControl() || it in "\\{}#" })
        { "Fill in path parameters and use a relative path" }
    val url=(root+path).toHttpUrl()
    require(url.host==root.toHttpUrl().host && url.port==443 && url.username.isEmpty() && url.password.isEmpty())
    if (':' in url.host || url.host.all { it.isDigit() || it=='.' }) require(publicAddress(InetAddress.getByName(url.host)))
    return url.toString()
}

internal fun graphqlPayload(query:String,variables:String):String {
    require(query.isNotBlank())
    return JSONObject().put("query",query).put("variables",JSONObject(variables.ifBlank { "{}" })).toString()
}

internal suspend fun socketProbe(endpoint:String,message:String):String = withTimeout(15000L) {
    val external=com.astracode.connectors.AstraOfflineNetwork.beginExternal()
    try {
    val result=CompletableDeferred<String>()
    val socket=webClient.newWebSocket(Request.Builder().url(endpoint.replaceFirst("https://","wss://")).build(),
        object:WebSocketListener() {
            override fun onOpen(webSocket:WebSocket,response:Response) {
                if (message.isNotEmpty() && !webSocket.send(message)) result.completeExceptionally(IllegalStateException("Send failed"))
            }
            override fun onMessage(webSocket:WebSocket,text:String) { result.complete(cleaned(text.take(16000))) }
            override fun onMessage(webSocket:WebSocket,bytes:okio.ByteString) { result.complete("Binary response · ${bytes.size} bytes") }
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) {
                result.completeExceptionally(IllegalStateException("WebSocket connection failed"))
            }
            override fun onClosing(webSocket:WebSocket,code:Int,reason:String) { result.complete("Server closed · $code") }
        })
    try { result.await() } finally { socket.cancel() }
    } finally { external.close() }
}

@Composable
internal fun Bench.apiExplorer() {
    var mode by remember { mutableStateOf("OpenAPI") }
    var endpoints by remember { mutableStateOf(emptyList<Operation>()) }
    choices(listOf("OpenAPI","GraphQL","WebSocket"),mode) {
        mode=it
        set("apiPath","")
        set("apiData","")
        report=""
    }
    Note("Use a public test service. Endpoints come from your HTTPS origin. Review each request before sending.")
    input("origin","HTTPS origin")
    if (mode=="OpenAPI") {
        input("spec","OpenAPI JSON file in project")
        task("Read documented operations",get("spec").isNotBlank()) {
            endpoints=emptyList()
            val raw=withContext(Dispatchers.IO) { requireNotNull(projectText(storage,get("spec"))) }
            endpoints=withContext(Dispatchers.Default) { documentedOperations(raw) }
            "${endpoints.size} operations · up to 250. Choose one to fill the form."
        }
        input("opFilter","Filter paths and summaries")
        Column(Modifier.heightIn(max=210.dp).verticalScroll(rememberScrollState())) {
            endpoints.filter { it.path.contains(get("opFilter"),true) || it.title.contains(get("opFilter"),true) }.forEach { op ->
                TextButton({
                    set("apiPath",op.path)
                    set("apiVerb",op.method)
                    set("apiData","")
                },enabled=idle) { Text("${op.method} ${op.path}  ${op.title}") }
            }
        }
        choices(listOf("GET","POST","PUT","PATCH","DELETE"),get("apiVerb").ifBlank { "GET" }) { set("apiVerb",it) }
    }
    val method=when(mode) { "GraphQL" -> "POST"; "WebSocket" -> "WSS"; else -> get("apiVerb").ifBlank { "GET" } }
    input("apiPath","Relative path with parameters filled in",2000)
    if (mode=="GraphQL") input("query","GraphQL operation",8000,lines=5)
    if (method !in setOf("GET","DELETE")) input("apiData",when(mode) {
        "GraphQL" -> "JSON variables"
        "WebSocket" -> "Optional first text frame"
        else -> "JSON body"
    },8000,lines=4)
    if (mode=="WebSocket") Note("The connection closes after one reply or 15 seconds.")
    task("Review and send",get("origin").isNotBlank() && get("apiPath").isNotBlank()) {
        val url=apiEndpoint(get("origin"),get("apiPath"))
        val payload=when {
            mode=="GraphQL" -> graphqlPayload(get("query"),get("apiData"))
            method in setOf("GET","DELETE") -> ""
            else -> get("apiData")
        }
        if (payload.isNotEmpty() && method!="WSS") org.json.JSONTokener(payload).nextValue()
        check(gate.review("Send $method request?",url+"\n"+payload+"\nThe service may change remote data.","Send"))
        if (method=="WSS") socketProbe(url,payload)
        else requestJson(url,method,payload).let { (status,body) -> "HTTP $status\n"+cleaned(body).take(18000) }
    }
    if (mode=="OpenAPI") contractControls()
    if (mode=="OpenAPI") task("Generate Kotlin request builder",get("origin").isNotBlank()) {
        val url=apiEndpoint(get("origin"),get("apiPath")).toHttpUrl()
        require(url.query==null && cleaned(url.toString())==url.toString()) { "Remove query parameters or credentials first" }
        val source=requestSource(url.toString(),method)
        makeFiles(mapOf("app/src/main/java/astraclient/ApiRequest.kt" to source))
        "Created astraclient.ApiRequest.kt. Call openRequest on an IO dispatcher and disconnect after use."
    }
}

internal fun requestSource(url:String,method:String):String {
    require(method in setOf("GET","POST","PUT","PATCH","DELETE"))
    val target=url.replace("\\","\\\\").replace("\"","\\\"").replace("$","\\$")
    return """package astraclient

import java.net.HttpURLConnection
import java.net.URL

fun openRequest(body: String? = null): HttpURLConnection {
    val connection = URL("$target").openConnection() as HttpURLConnection
    connection.instanceFollowRedirects = false
    connection.connectTimeout = 15000
    connection.readTimeout = 15000
    connection.requestMethod = "$method"
    if (body != null) {
        require(connection.requestMethod in listOf("POST", "PUT", "PATCH"))
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray()) }
    }
    return connection
}
"""
}
