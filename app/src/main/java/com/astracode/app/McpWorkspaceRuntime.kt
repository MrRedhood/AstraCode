package com.astracode.app

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal data class McpResourceEntry(val uri:String,val title:String)
internal data class McpPromptEntry(val name:String,val description:String,val args:Set<String>,val required:Set<String>)
internal data class McpSelection(val connection:McpConnection,val tool:McpToolDefinition)
internal data class McpPendingInput(val connection:McpConnection,val round:McpRoundRequest,val selection:McpSelection?=null,val forModel:Boolean=false,val startedNanos:Long=System.nanoTime(),val template:McpTemplate?=null)

internal fun parseMcpResource(row:JSONObject):McpResourceEntry {
    val uri=row.getString("uri")
    require(uri.length in 1..1200 && uri.none(Char::isISOControl) && cleaned(uri)==uri)
    return McpResourceEntry(uri,cleaned(row.optString("name",uri)).filterNot(Char::isISOControl).take(100))
}
internal fun parseMcpPrompt(row:JSONObject):McpPromptEntry {
    val name=row.getString("name");require(name.matches(Regex("[A-Za-z0-9_.-]{1,128}")))
    val array=row.optJSONArray("arguments") ?:org.json.JSONArray()
    require(array.length()<=20)
    val args=linkedSetOf<String>();val required=linkedSetOf<String>()
    for(i in 0 until array.length()) {
        val arg=array.getJSONObject(i)
        val key=arg.getString("name")
        require(key.matches(Regex("[A-Za-z_][A-Za-z0-9_.-]{0,63}")) && args.add(key))
        if(arg.optBoolean("required"))required+=key
    }
    return McpPromptEntry(name,cleaned(row.optString("description")).take(200),args,required)
}

/** One explicitly connected, ephemeral server per workspace. Credentials and results are never persisted. */
internal class McpWorkspaceRuntime {
    private val lock=Mutex()
    var pendingInput by mutableStateOf<McpPendingInput?>(null)
        private set
    var connection by mutableStateOf<McpConnection?>(null)
        private set
    var tools by mutableStateOf<List<McpToolDefinition>>(emptyList())
        private set
    var resources by mutableStateOf<List<McpResourceEntry>>(emptyList())
        private set
    var templates by mutableStateOf<List<McpTemplate>>(emptyList())
        private set
    var prompts by mutableStateOf<List<McpPromptEntry>>(emptyList())
        private set
    var selected by mutableStateOf<Map<String,String>>(emptyMap())
        private set
    var warnings by mutableStateOf<List<String>>(emptyList())
        private set

    private suspend fun discoverTools(client:McpConnection):Pair<List<McpToolDefinition>,List<String>> {
        if("tools" !in client.capabilities)return emptyList<McpToolDefinition>() to emptyList()
        val rows=client.list("tools/list","tools")
        val errors=mutableListOf<String>()
        val parsed=rows.mapNotNull { row ->
            try { parseMcpTool(row) }
            catch(_:Exception) {
                errors+="Unsupported or unsafe tool: "+cleaned(row.optString("name","unnamed")).filterNot(Char::isISOControl).take(100)
                null
            }
        }
        val duplicate=rows.map{it.optString("name")}.filter{it.isNotBlank()}.groupingBy{it}.eachCount().filterValues{it>1}.keys
        duplicate.forEach { errors+="Ambiguous duplicate tool: $it" }
        return parsed.filterNot{it.name in duplicate} to errors.take(100)
    }
    private fun applyTools(current:List<McpToolDefinition>) {
        tools=current
        selected=selected.filter { (name,digest)->current.any{it.name==name && it.digest==digest} }
    }
    private suspend fun refreshInternal(client:McpConnection) {
        val errors=mutableListOf<String>()
        try {
            val (current,issues)=discoverTools(client)
            applyTools(current);errors+=issues
        } catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){applyTools(emptyList());errors+="Could not complete tool discovery."}
        resources=try {
            if("resources" in client.capabilities) {
                val rows=client.list("resources/list","resources")
                val duplicates=rows.groupingBy{it.optString("uri")}.eachCount().filterValues{it>1}.keys
                if(duplicates.isNotEmpty())errors+="Ambiguous duplicate resources omitted."
                rows.mapNotNull{runCatching{parseMcpResource(it)}.getOrNull()}.filterNot{it.uri in duplicates}
            } else emptyList()
        } catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){errors+="Could not complete resource discovery.";emptyList()}
        templates=try{
            if("resources" in client.capabilities){
                val rows=client.list("resources/templates/list","resourceTemplates")
                val duplicates=rows.groupingBy{it.optString("uriTemplate")}.eachCount().filterValues{it>1}.keys
                rows.mapNotNull{runCatching{parseMcpTemplate(it)}.getOrNull()}.filterNot{it.uriTemplate in duplicates}
            }else emptyList()
        }catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){errors+="Resource templates unavailable or unsupported.";emptyList()}
        prompts=try {
            if("prompts" in client.capabilities) {
                val rows=client.list("prompts/list","prompts")
                val duplicates=rows.groupingBy{it.optString("name")}.eachCount().filterValues{it>1}.keys
                if(duplicates.isNotEmpty())errors+="Ambiguous duplicate prompts omitted."
                rows.mapNotNull{runCatching{parseMcpPrompt(it)}.getOrNull()}.filterNot{it.name in duplicates}
            } else emptyList()
        } catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){errors+="Could not complete prompt discovery.";emptyList()}
        warnings=errors
    }
    suspend fun connect(url:String,protocol:McpProtocol,bearer:String,transport:McpWireTransport=httpsMcpTransport) = lock.withLock {
        val client=McpConnection.connect(url,protocol,bearer,transport)
        val previous=connection
        connection=client;pendingInput=null;selected=emptyMap();tools=emptyList();resources=emptyList();templates=emptyList();prompts=emptyList();warnings=emptyList()
        try{previous?.closeSession()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){}
        refreshInternal(client)
    }
    suspend fun connectLocal(label:String,transport:LocalMcpStdioTransport,protocol:McpProtocol=McpProtocol.LEGACY)=lock.withLock{
        val client=McpConnection.connectLocal(label,transport,protocol)
        val previous=connection
        connection=client;pendingInput=null;selected=emptyMap();tools=emptyList();resources=emptyList();templates=emptyList();prompts=emptyList();warnings=emptyList()
        try{previous?.closeSession()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){}
        refreshInternal(client)
    }
    suspend fun refresh()=lock.withLock { refreshInternal(requireNotNull(connection)) }
    suspend fun disconnect()=lock.withLock {
        val current=connection
        connection=null;pendingInput=null;tools=emptyList();resources=emptyList();templates=emptyList();prompts=emptyList();selected=emptyMap();warnings=emptyList()
        try{current?.closeSession()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){}
    }
    fun select(name:String,enabled:Boolean) {
        if(!enabled){selected=selected-name;return}
        val item=requireNotNull(tools.singleOrNull{it.name==name})
        require(item.input.summary.length<=3500 && (name in selected || selected.size<8)) { "Model tool selection limit or schema exceeds chat context." }
        selected=selected+(name to item.digest)
    }
    fun hasTool(name:String)=tools.any{it.name==name}
    fun snapshot(name:String,forModel:Boolean):McpSelection? {
        val client=connection ?:return null
        val tool=tools.singleOrNull{it.name==name} ?:return null
        if(forModel && selected[name]!=tool.digest)return null
        return McpSelection(client,tool)
    }
    fun catalog(filter:String):String {
        val available=tools.filter{selected[it.name]==it.digest}
        val query=filter.trim().removePrefix("mcp:")
        if(query=="all" || query.isBlank())return available.joinToString("\n"){ "mcp:"+it.name+" · "+it.description.take(100)+" · use CATALOG mcp:"+it.name+" for schema" }
        return available.filter{it.name==query}.joinToString("\n"){it.catalogLabel()}
    }
    suspend fun call(snapshot:McpSelection,args:String,forModel:Boolean):McpTextResult=lock.withLock {
        require(pendingInput==null){"Review or discard the existing MCP input request first."}
        require(connection===snapshot.connection && tools.any{it.name==snapshot.tool.name && it.digest==snapshot.tool.digest})
        if(forModel)require(selected[snapshot.tool.name]==snapshot.tool.digest)
        snapshot.tool.compile(args,snapshot.connection.protocol==McpProtocol.MODERN)
        // No stale schema or unknown tool mutation: recheck discovery under the reviewed endpoint before dispatch.
        val (fresh,issues)=discoverTools(snapshot.connection)
        applyTools(fresh);warnings=issues
        val exact=fresh.singleOrNull{it.name==snapshot.tool.name && it.digest==snapshot.tool.digest}
        require(exact!=null && (!forModel || selected[exact.name]==exact.digest)) { "MCP tool definition changed. Review and choose it again; no call sent." }
        try{snapshot.connection.callTool(exact,args)}catch(input:McpInputRequired){
            pendingInput=McpPendingInput(snapshot.connection,input.round,snapshot,forModel)
            McpTextResult(false,requireNotNull(input.message))
        }
    }
    suspend fun resource(client:McpConnection,uri:String):String=lock.withLock {
        require(pendingInput==null){"Review or discard the existing MCP input request first."}
        require(connection===client && resources.any{it.uri==uri})
        try{client.readResource(uri)}catch(input:McpInputRequired){pendingInput=McpPendingInput(client,input.round);throw input}
    }
    suspend fun prompt(client:McpConnection,name:String,args:String):String=lock.withLock {
        require(pendingInput==null){"Review or discard the existing MCP input request first."}
        require(connection===client)
        val item=requireNotNull(prompts.singleOrNull{it.name==name})
        require(args.length<=6000 && cleaned(args)==args)
        val obj=ContractJson(args).parse() as? Map<*,*> ?:error("Use JSON object arguments.")
        require(obj.keys.all{it in item.args} && obj.keys.containsAll(item.required) && obj.values.all{it is String})
        try{client.getPrompt(name,args)}catch(input:McpInputRequired){pendingInput=McpPendingInput(client,input.round);throw input}
    }
    suspend fun templateResource(client:McpConnection,template:McpTemplate,values:Map<String,String>):String=lock.withLock{
        require(pendingInput==null && connection===client && template in templates)
        val uri=template.expand(values)
        try{client.readResource(uri)}catch(input:McpInputRequired){pendingInput=McpPendingInput(client,input.round,template=template);throw input}
    }
    suspend fun completePrompt(client:McpConnection,name:String,argument:String,prefix:String,context:Map<String,String>):McpCompletionResult=lock.withLock{
        require(pendingInput==null && connection===client)
        val prompt=requireNotNull(prompts.singleOrNull{it.name==name})
        require(argument in prompt.args && context.keys.all{it in prompt.args && it!=argument})
        client.complete("ref/prompt",name,argument,prefix,context)
    }
    suspend fun completeTemplate(client:McpConnection,template:McpTemplate,argument:String,prefix:String,context:Map<String,String>):McpCompletionResult=lock.withLock{
        require(pendingInput==null && connection===client && template in templates)
        require(argument in template.variables && context.keys.all{it in template.variables && it!=argument})
        client.complete("ref/resource",template.uriTemplate,argument,prefix,context)
    }
    suspend fun listen(client:McpConnection,filter:McpNoticeFilter,transport:McpSubscriptionTransport=httpsMcpSubscriptionTransport):McpSubscriptionReceipt=lock.withLock{
        require(pendingInput==null && connection===client && filter.any)
        require((!filter.tools || "tools" in client.capabilities) && (!filter.prompts || "prompts" in client.capabilities) && (!filter.resources || "resources" in client.capabilities) && filter.uris.all{uri->resources.any{it.uri==uri}})
        fun invalidate(requested:McpNoticeFilter){
            if(requested.tools)applyTools(emptyList())
            if(requested.prompts)prompts=emptyList()
            if(requested.resources){resources=emptyList();templates=emptyList()}else if(requested.uris.isNotEmpty())resources=resources.filterNot{it.uri in requested.uris}
        }
        val receipt=try{client.listen(filter,transport)}catch(error:Throwable){invalidate(filter);warnings=warnings+"Subscription interrupted; refresh affected catalog before use.";throw error}
        receipt.notice?.let{notice->
            val affected=when(notice.method){
                "notifications/tools/list_changed"->McpNoticeFilter(tools=true)
                "notifications/prompts/list_changed"->McpNoticeFilter(prompts=true)
                "notifications/resources/list_changed"->McpNoticeFilter(resources=true)
                "notifications/resources/updated"->McpNoticeFilter(uris=setOf(requireNotNull(notice.uri)))
                else->error("Unknown notification.")
            }
            invalidate(affected);warnings=warnings+"Verified catalog change notification; refresh before use."
        }
        receipt
    }
    fun discardPending(expected:McpPendingInput){require(pendingInput===expected);expected.connection.discardRound(expected.round);pendingInput=null}
    suspend fun resumeInput(expected:McpPendingInput,answers:Map<String,Pair<String,String>>):McpTextResult=lock.withLock{
        require(pendingInput===expected && connection===expected.connection){"Input request or connection changed."}
        require(System.nanoTime()-expected.startedNanos in 0..300_000_000_000L){"Input request expired; discard it. No continuation sent."}
        expected.round.responses(answers)
        val client=expected.connection
        val tool=expected.selection?.let{selection->
            if(expected.forModel)require(selected[selection.tool.name]==selection.tool.digest)
            val (current,issues)=discoverTools(client)
            applyTools(current);warnings=issues
            requireNotNull(current.singleOrNull{it.name==selection.tool.name && it.digest==selection.tool.digest}){"MCP tool definition changed; discard and begin a new reviewed call."}
        }
        val params=JSONObject(expected.round.originalParams)
        when(expected.round.method){
            "tools/call"->require(tool!=null)
            "resources/read"->require(resources.any{it.uri==params.getString("uri")} || expected.template?.let{it in templates}==true)
            "prompts/get"->require(prompts.any{it.name==params.getString("name")})
        }
        // A dispatched continuation is consumed before network execution. Ambiguous failures cannot be replayed.
        pendingInput=null
        val result=try{client.continueRound(expected.round,answers)}catch(input:McpInputRequired){
            pendingInput=expected.copy(round=input.round)
            return@withLock McpTextResult(false,requireNotNull(input.message))
        }
        when(expected.round.method){
            "tools/call"->mcpToolTextResult(requireNotNull(tool),result)
            "resources/read"->mcpReferenceText(result.getJSONArray("contents")).let{McpTextResult(it!=com.astracode.connectors.ExternalInstructionGuard.NOTICE,it)}
            "prompts/get"->{
                val messages=result.getJSONArray("messages");require(messages.length()<=100)
                val content=org.json.JSONArray()
                for(i in 0 until messages.length())content.put(messages.getJSONObject(i).getJSONObject("content"))
                mcpReferenceText(content).let{McpTextResult(it!=com.astracode.connectors.ExternalInstructionGuard.NOTICE,it)}
            }
            else->error("Unsupported input continuation.")
        }
    }
}
