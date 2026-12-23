package com.astracode.app

import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*

internal data class RequestStep(val method:String,val path:String,val body:String,val expected:Int) {
    fun json() = JSONObject().put("method",method).put("path",path).put("body",body).put("status",expected)
    fun validate() {
        require(method in listOf("GET","POST","PUT","PATCH","DELETE") && expected in 100..599)
        require(path.startsWith("/") && !path.startsWith("//") && !path.contains('\\') && path.length<=2000 && path.none(Char::isISOControl) && '#' !in path)
        require(body.length<=12000 && (body.isBlank() || method !in listOf("GET","DELETE")))
    }
}
internal fun parseRequests(raw:String):List<RequestStep> {
    val list = JSONArray(raw)
    require(list.length()<=12)
    return List(list.length()) { i ->
        val obj = list.getJSONObject(i)
        RequestStep(obj.getString("method"),obj.getString("path"),obj.getString("body"),obj.getInt("status")).also { it.validate() }
    }
}
internal fun substitutePrevious(path:String,prev:JSONObject):String =
    Regex("""\{\{previous\.([A-Za-z0-9_]+)}}""").replace(path) {
        val raw = prev.get(it.groupValues[1])
        require(raw is String || raw is Number) { "Previous value must be a string or number ID" }
        val value = raw.toString()
        require(value.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) { "Previous value must be a simple ID" }
        value
    }
internal fun httpsRoot(raw:String):String {
    val url = raw.trim().toHttpUrl()
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.port==443 &&
        url.query==null && url.fragment==null && url.encodedPath=="/") { "Enter a public HTTPS origin without a path" }
    return url.toString().removeSuffix("/")
}
internal suspend fun requestJson(url:String,method:String="GET",body:String="",headers:Map<String,String> = emptyMap()):Pair<Int,String> =
    runInterruptible(Dispatchers.IO) {
        require(url.toHttpUrl().isHttps)
        val payload = if (method in setOf("GET","DELETE")) null else body.toRequestBody("application/json".toMediaType())
        val builder = Request.Builder().url(url).method(method,payload)
        headers.forEach { (k,v) -> builder.header(k,v) }
        webClient.newCall(builder.build()).execute().use { response ->
            response.code to response.peekBody(65536).string()
        }
    }

internal data class ReviewedRequestStep(val index:Int,val url:String,val method:String,val body:String,
    val expected:Int,val sendsBearer:Boolean) {
    fun details()= "$method $url\nExpected HTTP $expected\nSession bearer: "+(if(sendsBearer)"included (value hidden)" else "none")+
        "\nBody:\n"+body.ifEmpty { "(empty)" }+
        "\nRequest may change remote information depending on its method and endpoint. Completed earlier steps cannot be undone."
}

internal suspend fun requestSequence(raw:String,steps:List<RequestStep>,bearer:String,
    review:suspend (ReviewedRequestStep)->Boolean,
    observe:suspend (ReviewedRequestStep,Int)->Unit={_,_->},
    send:suspend (String,String,String,Map<String,String>)->Pair<Int,String> = ::requestJson):String {
    require(steps.isNotEmpty() && steps.size<=12)
    val root = httpsRoot(raw)
    val headers = if (bearer.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $bearer")
    var previous = JSONObject()
    val log = mutableListOf<String>()
    for ((i,step) in steps.withIndex()) {
        currentCoroutineContext().ensureActive()
        step.validate()
        val path = substitutePrevious(step.path,previous)
        val parsedUrl=(root+path).toHttpUrl()
        require(parsedUrl.host==root.toHttpUrl().host && parsedUrl.fragment==null && parsedUrl.port==443)
        val url=parsedUrl.toString()
        val body = substitutePrevious(step.body,previous)
        require("{{previous." !in path && "{{previous." !in body) { "Unresolved request variable" }
        if (body.isNotBlank()) ContractJson(body).parse()
        val exact=ReviewedRequestStep(i+1,url,step.method,body,step.expected,bearer.isNotBlank())
        check(review(exact)) {
            "Step ${i+1} declined. Earlier requests may already have completed. Stopped."
        }
        currentCoroutineContext().ensureActive()
        val (status,text) = send(url,step.method,body,headers)
        observe(exact,status)
        log.add("${i+1} · ${step.method} · HTTP $status")
        check(status==step.expected) { log.joinToString("\n")+" · expected ${step.expected}. Stopped." }
        previous = runCatching {
            require(ContractJson(text).parse() is Map<*,*>)
            JSONObject(text)
        }.getOrDefault(JSONObject())
    }
    return log.joinToString("\n")
}

internal enum class CloudService { Firebase, Supabase }

internal fun cloudOrigin(service:CloudService,raw:String):String {
    val root = httpsRoot(raw)
    val host = root.toHttpUrl().host
    require(when(service) {
        CloudService.Firebase -> host.endsWith(".firebaseio.com") || host.endsWith(".firebasedatabase.app")
        CloudService.Supabase -> host.endsWith(".supabase.co")
    }) { "Use your $service project endpoint" }
    return root
}
internal suspend fun cloudRead(service:CloudService,raw:String,key:String,email:String,phrase:String,resource:String):String {
    val base = cloudOrigin(service,raw)
    require(resource.matches(Regex("[a-zA-Z0-9_]{1,90}"))) { "Enter one table or collection name" }
    require(key.isNotBlank() && !key.startsWith("sb_secret_") && (service!=CloudService.Supabase || key.startsWith("sb_publishable_"))) {
        "Use a Firebase web API key or Supabase publishable key"
    }
    val firebase = service==CloudService.Firebase
    val headers = if (firebase) mutableMapOf<String,String>() else mutableMapOf("apikey" to key)
    var session = ""
    if (email.isNotBlank() || phrase.isNotBlank()) {
        require(email.isNotBlank() && phrase.isNotBlank()) { "Enter both email and password" }
        val login = if (firebase) "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword".toHttpUrl().newBuilder()
            .addQueryParameter("key",key).build().toString() else "$base/auth/v1/token?grant_type=password"
        val body = JSONObject().put("email",email).put("password",phrase)
        if (firebase) body.put("returnSecureToken",true)
        val (code,response) = requestJson(login,"POST",body.toString(),headers)
        require(code==200) { "Sign-in failed · HTTP $code" }
        session = JSONObject(response).getString(if (firebase) "idToken" else "access_token")
    }
    val url = if (firebase) {
        val query = "$base/$resource.json".toHttpUrl().newBuilder().addQueryParameter("shallow","true")
        if (session.isNotEmpty()) query.addQueryParameter("auth",session)
        query.build().toString()
    } else {
        if (session.isNotEmpty()) headers["Authorization"]="Bearer $session"
        "$base/rest/v1/$resource?select=*&limit=10"
    }
    val (code,rows) = requestJson(url,headers=headers)
    require(code==200) { "Read failed · HTTP $code. Check your table, database rules and account." }
    return "$service · $resource · "+(if (session.isBlank()) "Anonymous" else "Signed in")+"\n"+cleaned(rows).take(5000)
}

internal fun stringTable(xml:String):Map<String,String> {
    val root = xmlRoot(xml)
    require(root.tagName=="resources")
    val nodes = root.getElementsByTagName("string")
    return buildMap {
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as org.w3c.dom.Element
            if (node.getAttribute("translatable")!="false") put(node.getAttribute("name"),node.textContent)
        }
    }
}

internal fun localeFile(module:String,language:String):String {
    require(module.matches(Regex("[A-Za-z0-9_-]+")) && (language.isEmpty() || language.matches(Regex("[a-z]{2,3}(-r[A-Z]{2})?"))))
    return "$module/src/main/res/values"+(if (language.isBlank()) "" else "-$language")+"/strings.xml"
}

internal fun updateString(xml:String?,key:String,value:String,original:String?=null):String {
    require(key.matches(Regex("[a-z][a-z0-9_]{0,89}")) && value.isNotBlank() && value.length<=1500)
    val placeholders = Regex("""%(?:\d+\$)?[a-zA-Z%]""")
    fun formats(text:String) = placeholders.findAll(text).map { it.value }.sorted().toList()
    if (original!=null) require(formats(original)==formats(value)) { "Match all format placeholders" }
    val text = xml ?: "<resources>\n</resources>\n"
    val escaped = value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
        .replace("'","\\'").replace("\"","\\\"").replace("\n","\\n")
    val entry = "<string name=\"$key\">$escaped</string>"
    val pattern = Regex("""<string\s+name\s*=\s*["']$key["']\s*>[^<]*</string>""")
    val next = if (pattern.containsMatchIn(text)) pattern.replaceFirst(text,Regex.escapeReplacement(entry))
        else {
            require(key !in stringTable(text) && text.contains("</resources>") && !Regex("""name=["']$key["']""").containsMatchIn(text)) { "Edit formatted or protected entries in the editor" }
            text.replace("</resources>","    $entry\n</resources>")
        }
    require(key in stringTable(next))
    return next
}

internal data class StringCandidate(val path:String,val match:String,val value:String)
internal fun literals(files:Map<String,String>,module:String):List<StringCandidate> = buildList {
    files.filterKeys { it.startsWith("$module/src/main/res/layout") && it.endsWith(".xml") }.forEach { (path,text) ->
        Regex("""android:(?:text|hint|contentDescription)="([^@?&"\\][^"&\\]{0,119})"""").findAll(text).forEach { match ->
            add(StringCandidate(path,match.value,match.groupValues[1]))
        }
    }
}.distinct().take(100)
