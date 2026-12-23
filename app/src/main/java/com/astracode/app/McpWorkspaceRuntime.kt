package com.astracode.app

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal data class McpResourceEntry(val uri:String,val title:String)
internal data class McpPromptEntry(val name:String,val description:String,val args:Set<String>,val required:Set<String>)
internal data class McpSelection(val connection:McpConnection,val tool:McpToolDefinition)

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
    var connection by mutableStateOf<McpConnection?>(null)
        private set
    var tools by mutableStateOf<List<McpToolDefinition>>(emptyList())
        private set
    var resources by mutableStateOf<List<McpResourceEntry>>(emptyList())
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
        connection=client;selected=emptyMap();tools=emptyList();resources=emptyList();prompts=emptyList();warnings=emptyList()
        try{previous?.closeSession()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){}
        refreshInternal(client)
    }
    suspend fun connectLocal(label:String,transport:LocalMcpStdioTransport)=lock.withLock{
        val client=McpConnection.connectLocal(label,transport)
        val previous=connection
        connection=client;selected=emptyMap();tools=emptyList();resources=emptyList();prompts=emptyList();warnings=emptyList()
        try{previous?.closeSession()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){}
        refreshInternal(client)
    }
    suspend fun refresh()=lock.withLock { refreshInternal(requireNotNull(connection)) }
    suspend fun disconnect()=lock.withLock {
        val current=connection
        connection=null;tools=emptyList();resources=emptyList();prompts=emptyList();selected=emptyMap();warnings=emptyList()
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
        require(connection===snapshot.connection && tools.any{it.name==snapshot.tool.name && it.digest==snapshot.tool.digest})
        if(forModel)require(selected[snapshot.tool.name]==snapshot.tool.digest)
        snapshot.tool.compile(args,snapshot.connection.protocol==McpProtocol.MODERN)
        // No stale schema or unknown tool mutation: recheck discovery under the reviewed endpoint before dispatch.
        val (fresh,issues)=discoverTools(snapshot.connection)
        applyTools(fresh);warnings=issues
        val exact=fresh.singleOrNull{it.name==snapshot.tool.name && it.digest==snapshot.tool.digest}
        require(exact!=null && (!forModel || selected[exact.name]==exact.digest)) { "MCP tool definition changed. Review and choose it again; no call sent." }
        snapshot.connection.callTool(exact,args)
    }
    suspend fun resource(client:McpConnection,uri:String):String=lock.withLock {
        require(connection===client && resources.any{it.uri==uri})
        client.readResource(uri)
    }
    suspend fun prompt(client:McpConnection,name:String,args:String):String=lock.withLock {
        require(connection===client)
        val item=requireNotNull(prompts.singleOrNull{it.name==name})
        require(args.length<=6000 && cleaned(args)==args)
        val obj=ContractJson(args).parse() as? Map<*,*> ?:error("Use JSON object arguments.")
        require(obj.keys.all{it in item.args} && obj.keys.containsAll(item.required) && obj.values.all{it is String})
        client.getPrompt(name,args)
    }
}
