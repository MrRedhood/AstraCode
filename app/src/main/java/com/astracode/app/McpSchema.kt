package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

private val mcpToolName=Regex("[A-Za-z0-9_.-]{1,128}")
private val mcpFieldName=Regex("[A-Za-z_][A-Za-z0-9_.-]{0,63}")
private val mcpParamHeader=Regex("[A-Za-z0-9-]{1,60}")
private val supportedSchemaKeys=setOf("\$schema","type","properties","required","additionalProperties","items","enum","const",
    "minLength","maxLength","minItems","maxItems","minimum","maximum","description","title","default","examples","x-mcp-header")
private val schemaTypes=setOf("object","array","string","integer","number","boolean","null")

private fun objectMap(value:Any?):Map<*,*> = value as? Map<*,*> ?:error("Expected JSON object.")
private fun schemaInt(value:Any?):Int=(value as? BigDecimal ?:error("Expected integer bound.")).intValueExact().also{require(it in 0..12000)}
private fun equalJson(a:Any?,b:Any?):Boolean=when {
    a is BigDecimal && b is BigDecimal -> a.compareTo(b)==0
    a is Map<*,*> && b is Map<*,*> -> a.keys==b.keys && a.keys.all{equalJson(a[it],b[it])}
    a is List<*> && b is List<*> -> a.size==b.size && a.indices.all{equalJson(a[it],b[it])}
    else->a==b
}

internal data class McpHeaderBinding(val path:List<String>,val header:String)
internal class McpBoundedSchema private constructor(private val root:Map<*,*>,val headers:List<McpHeaderBinding>,val summary:String) {
    fun requireValue(value:Any?) { checkValue(root,value,0,"argument") }
    fun parameterHeaders(value:Map<*,*>):Map<String,String> = buildMap {
        for(binding in headers) {
            var item:Any?=value
            for(part in binding.path)item=(item as? Map<*,*>)?.get(part)
            if(item==null)continue
            val string=when(item) {
                is String->item
                is Boolean->item.toString()
                is BigDecimal->item.longValueExact().also{require(it in -9007199254740991L..9007199254740991L)}.toString()
                else->error("Unsupported mirrored MCP parameter value.")
            }
            require(string.length<=1000 && cleaned(string)==string) { "Mirrored MCP header contains protected data or exceeds its bound." }
            put("Mcp-Param-"+binding.header,mcpHeaderValue(string))
        }
    }

    companion object {
        fun parse(raw:String,objectRoot:Boolean):McpBoundedSchema {
            require(raw.length<=24000)
            val root=objectMap(ContractJson(raw).parse())
            val bindings=mutableListOf<McpHeaderBinding>();val used=hashSetOf<String>();var count=0
            fun visit(schema:Map<*,*>,depth:Int,path:List<String>,static:Boolean,rootNode:Boolean) {
                require(++count<=512 && depth<=16)
                require(schema.keys.all{it is String && it in supportedSchemaKeys}) { "Unsupported JSON Schema keyword; no remote call." }
                if(schema.containsKey("\$schema"))require(rootNode && schema["\$schema"]=="https://json-schema.org/draft/2020-12/schema") { "Unsupported schema dialect." }
                val type=schema["type"] as? String ?:error("Schema type must be explicit.")
                require(type in schemaTypes)
                if(rootNode && objectRoot)require(type=="object")
                if(schema.containsKey("enum"))require((schema["enum"] as? List<*> ?:error("Invalid enum.")).size in 1..100)
                for(k in listOf("minLength","maxLength","minItems","maxItems"))if(schema.containsKey(k))schemaInt(schema[k])
                for(k in listOf("minimum","maximum"))if(schema.containsKey(k))require(schema[k] is BigDecimal)
                if(schema.containsKey("x-mcp-header")) {
                    val name=schema["x-mcp-header"] as? String ?:error("Invalid header annotation.")
                    require(static && path.isNotEmpty() && type in setOf("string","integer","boolean") && name.matches(mcpParamHeader) &&
                        used.add(name.lowercase()) && listOf("token","password","secret","authorization","api-key","apikey","credential").none{name.contains(it,true)}) {
                        "Unsupported, duplicate or sensitive MCP header annotation."
                    }
                    bindings+=McpHeaderBinding(path,name)
                }
                if(type=="object") {
                    val fields=if(schema.containsKey("properties"))objectMap(schema["properties"]) else emptyMap<Any?,Any?>()
                    require(fields.size<=64 && fields.keys.all{it is String && it.matches(mcpFieldName)})
                    val required=schema["required"] as? List<*> ?:if(schema.containsKey("required"))error("Invalid required field list.") else emptyList<Any?>()
                    require(required.distinct().size==required.size && required.all{it in fields.keys})
                    fields.forEach{(key,child)->visit(objectMap(child),depth+1,path+(key as String),static,false)}
                    if(schema.containsKey("additionalProperties")) {
                        val additional=schema["additionalProperties"]
                        if(additional !is Boolean)visit(objectMap(additional),depth+1,emptyList(),false,false)
                    }
                } else require(listOf("properties","required","additionalProperties").none{schema.containsKey(it)})
                if(type=="array") { if(schema.containsKey("items"))visit(objectMap(schema["items"]),depth+1,emptyList(),false,false) }
                else require(!schema.containsKey("items"))
                if(type!="string")require(listOf("minLength","maxLength").none{schema.containsKey(it)})
                if(type!="array")require(listOf("minItems","maxItems").none{schema.containsKey(it)})
                if(type !in setOf("integer","number"))require(listOf("minimum","maximum").none{schema.containsKey(it)})
            }
            visit(root,0,emptyList(),true,true)
            fun compact(schema:Map<*,*>):JSONObject=JSONObject().apply {
                schema.forEach{(key,value)->
                    if(key !in setOf("description","title","default","examples","\$schema","x-mcp-header"))when(key) {
                        "properties" -> put(key as String,JSONObject().apply{objectMap(value).forEach{(name,child)->put(name as String,compact(objectMap(child)))}})
                        "items" -> put(key as String,compact(objectMap(value)))
                        "additionalProperties"->put(key as String,if(value is Map<*,*>)compact(value) else value)
                        else->put(key as String,jsonValue(value))
                    }
                }
            }
            val summary=compact(root).toString()
            require(summary.length<=12000 && cleaned(summary)==summary && ExternalInstructionGuard.detect(summary).isEmpty())
            return McpBoundedSchema(root,bindings,summary)
        }
        private fun checkValue(schema:Map<*,*>,value:Any?,depth:Int,path:String) {
            require(depth<=16)
            val type=schema["type"]
            val matches=when(type) {
                "object"->value is Map<*,*>
                "array"->value is List<*>
                "string"->value is String
                "integer"->value is BigDecimal && runCatching{value.toBigIntegerExact()}.isSuccess
                "number"->value is BigDecimal
                "boolean"->value is Boolean
                "null"->value==null
                else->false
            }
            require(matches){"Wrong JSON type at $path."}
            if(schema.containsKey("const"))require(equalJson(value,schema["const"])){"Constant mismatch at $path."}
            (schema["enum"] as? List<*>)?.let{require(it.any{candidate->equalJson(candidate,value)}){"Enum mismatch at $path."}}
            when(value) {
                is Map<*,*>->{
                    val props=schema["properties"]?.let(::objectMap).orEmpty()
                    val required=schema["required"] as? List<*> ?:emptyList<Any?>()
                    require(value.size<=64 && value.keys.containsAll(required))
                    value.forEach{(key,item)->
                        require(key is String && key.matches(mcpFieldName))
                        val child=props[key]
                        if(child!=null)checkValue(objectMap(child),item,depth+1,"$path.$key")
                        else {
                            val additional=schema["additionalProperties"]
                            require(additional!=false){"Unknown field at $path."}
                            if(additional is Map<*,*>)checkValue(additional,item,depth+1,"$path.$key")
                        }
                    }
                }
                is List<*>->{
                    val min=schema["minItems"]?.let(::schemaInt)?:0;val max=schema["maxItems"]?.let(::schemaInt)?:200
                    require(value.size in min..minOf(max,200))
                    schema["items"]?.let{child->value.forEachIndexed{i,item->checkValue(objectMap(child),item,depth+1,"$path[$i]")}}
                }
                is String->{
                    val min=schema["minLength"]?.let(::schemaInt)?:0;val max=schema["maxLength"]?.let(::schemaInt)?:6000
                    val length=value.codePointCount(0,value.length);require(length in min..minOf(max,6000))
                }
                is BigDecimal->{
                    (schema["minimum"] as? BigDecimal)?.let{require(value>=it)}
                    (schema["maximum"] as? BigDecimal)?.let{require(value<=it)}
                }
            }
        }
    }
}
private fun jsonValue(value:Any?):Any=when(value) {
    null->JSONObject.NULL
    is Map<*,*>->JSONObject().apply{value.forEach{(k,v)->put(k as String,jsonValue(v))}}
    is List<*>->JSONArray(value.map(::jsonValue))
    else->value
}
internal data class McpToolDefinition(val name:String,val description:String,val input:McpBoundedSchema,val output:McpBoundedSchema?,
    val digest:String) {
    fun compile(args:String,modern:Boolean):Map<String,String> {
        require(args.length<=6000 && cleaned(args)==args) { "Remove protected values and use bounded JSON arguments." }
        val value=objectMap(ContractJson(args).parse());input.requireValue(value)
        return if(modern)input.parameterHeaders(value) else emptyMap()
    }
    fun catalogLabel()="mcp:$name · "+description+" · input JSON schema "+input.summary
}
internal fun parseMcpTool(row:JSONObject):McpToolDefinition {
    val name=row.getString("name");require(name.matches(mcpToolName))
    val rawDescription=if(row.has("description"))row.get("description") as? String ?:error("Invalid tool description.") else ""
    require(rawDescription.length<=10000)
    val description=cleaned(rawDescription).take(300)
    require(ExternalInstructionGuard.detect(description).isEmpty()) { "Suspicious tool description withheld." }
    val inputText=row.getJSONObject("inputSchema").toString()
    val outputText=if(row.has("outputSchema"))row.getJSONObject("outputSchema").toString() else null
    val input=McpBoundedSchema.parse(inputText,true)
    val output=outputText?.let{McpBoundedSchema.parse(it,false).also { schema -> require(schema.headers.isEmpty()) }}
    require(ExternalInstructionGuard.detect(input.summary).isEmpty())
    return McpToolDefinition(name,description,input,output,contentId((name+"\n"+rawDescription+"\n"+inputText+"\n"+outputText).toByteArray()))
}
internal data class McpTextResult(val ok:Boolean,val text:String,val quarantined:Boolean=false)
internal fun mcpReferenceText(items:JSONArray):String {
    require(items.length()<=100)
    val text=buildString {
        for(i in 0 until items.length()) {
            val item=items.getJSONObject(i)
            if(item.has("text") && item.optString("type","text")=="text")appendLine(item.get("text") as? String ?:error("Invalid MCP text content."))
            else appendLine("[Non-text content omitted]")
            require(length<=24000) { "MCP text result exceeds the local bound." }
        }
    }
    val safe=cleaned(text)
    return if(ExternalInstructionGuard.detect(safe).isNotEmpty())ExternalInstructionGuard.NOTICE else safe
}
internal fun mcpToolTextResult(tool:McpToolDefinition,result:JSONObject):McpTextResult {
    require(result.has("content") || result.has("structuredContent")) { "MCP tool result has no content field." }
    val content=if(result.has("content"))result.getJSONArray("content") else JSONArray()
    val error=if(result.has("isError"))result.get("isError") as? Boolean ?:error("Invalid MCP error status.") else false
    val text=mcpReferenceText(content)
    val structured=if(result.has("structuredContent")) {
        val value=result.get("structuredContent")
        val raw=if(value===JSONObject.NULL)"null" else if(value is String)JSONObject.quote(value) else value.toString()
        val parsed=ContractJson(raw).parse()
        if(!error)tool.output?.requireValue(parsed)
        val safe=cleaned(raw)
        safe.take(12000)+(if(safe.length>12000)"\n[Structured result excerpt truncated]" else "")
    } else ""
    if(tool.output!=null && !error)require(result.has("structuredContent")) { "Declared MCP output schema but no structured result." }
    val combined=listOf(text,structured).filter{it.isNotBlank()}.joinToString("\n")
    if(text==ExternalInstructionGuard.NOTICE || ExternalInstructionGuard.detect(combined).isNotEmpty())
        return McpTextResult(false,ExternalInstructionGuard.NOTICE,true)
    return McpTextResult(!error,(combined.take(5900)+(if(combined.length>5900)"\n[MCP result excerpt truncated]" else "")).ifBlank { if(error)"MCP tool reported an error." else "MCP server returned an empty result." })
}
