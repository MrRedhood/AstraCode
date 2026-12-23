package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard
import org.json.JSONObject
import org.json.JSONArray
import java.net.URI
import java.time.LocalDate
import java.time.OffsetDateTime

internal data class McpForm(val key:String,val message:String,val displaySchema:String,val schema:McpBoundedSchema,val formats:Map<String,String>){
    fun checkedContent(raw:String):JSONObject{
        require(raw.length<=6000 && cleaned(raw)==raw && ExternalInstructionGuard.detect(raw).isEmpty())
        val obj=ContractJson(raw).parse() as? Map<*,*> ?:error("Form response must be a JSON object.")
        schema.requireValue(obj)
        for((field,format) in formats){
            val value=obj[field] ?:continue
            require(value is String)
            when(format){
                "email"->require(value.matches(Regex("[^\\s@]{1,160}@[^\\s@.]+(?:[.][^\\s@.]+)+")))
                "uri"->require(URI(value).isAbsolute && URI(value).userInfo==null)
                "date"->LocalDate.parse(value)
                "date-time"->OffsetDateTime.parse(value)
                else->error("Unsupported form format.")
            }
        }
        return JSONObject(raw)
    }
}
private val sensitiveForm=Regex("(?i)password|passphrase|api[ _-]?key|access[ _-]?token|refresh[ _-]?token|client[ _-]?secret|credential|credit[ _-]?card|payment[ _-]?card|security[ _-]?code|one[ _-]?time[ _-]?code|social[ _-]?security")
private fun safeFormText(text:String,max:Int):String{
    require(text.length<=max && cleaned(text)==text && !sensitiveForm.containsMatchIn(text) && ExternalInstructionGuard.detect(text).isEmpty()){"Unsafe or unsupported MCP form disclosure request."}
    return text
}
internal fun parseMcpForm(key:String,entry:JSONObject):McpForm{
    require(key.matches(Regex("[A-Za-z0-9_.-]{1,128}")) && entry.getString("method")=="elicitation/create")
    val params=entry.getJSONObject("params")
    require(params.optString("mode","form")=="form")
    val message=safeFormText(params.getString("message"),1200)
    val original=params.getJSONObject("requestedSchema")
    val display=safeFormText(original.toString(),12000)
    require(original.getString("type")=="object")
    val props=original.getJSONObject("properties")
    require(props.length() in 1..24)
    val canonical=JSONObject(original.toString()).put("additionalProperties",false)
    val outProps=canonical.getJSONObject("properties")
    val formats=linkedMapOf<String,String>()
    fun enumAlternatives(array:JSONArray):JSONArray{
        require(array.length() in 1..100)
        val values=JSONArray()
        for(i in 0 until array.length()){
            val alternative=array.getJSONObject(i)
            require(alternative.keys().asSequence().toSet()==setOf("const","title"))
            safeFormText(alternative.getString("title"),160)
            values.put(safeFormText(alternative.getString("const"),1000))
        }
        return values
    }
    for(field in props.keys().asSequence()){
        safeFormText(field,64)
        val row=outProps.getJSONObject(field)
        val type=row.getString("type")
        require(type in setOf("string","number","integer","boolean","array"))
        require(!row.has("x-mcp-header")&&!row.has("const"))
        if(row.has("format")){
            require(type=="string")
            val format=row.remove("format") as? String ?:error("Invalid form format")
            require(format in setOf("email","uri","date","date-time"));formats[field]=format
        }
        if(row.has("oneOf")){
            require(type=="string"&&!row.has("enum"))
            row.put("enum",enumAlternatives(row.remove("oneOf") as? JSONArray ?:error("Invalid enum alternatives.")))
        }
        if(type=="array"){
            val items=row.getJSONObject("items")
            if(!items.has("type") && items.has("anyOf"))items.put("type","string")
            require(items.getString("type")=="string")
            if(items.has("anyOf")){
                require(!items.has("enum"))
                items.put("enum",enumAlternatives(items.remove("anyOf") as? JSONArray ?:error("Invalid enum alternatives.")))
            }
            require(items.has("enum") && items.keys().asSequence().toSet()==setOf("type","enum"))
        }
    }
    val schema=McpBoundedSchema.parse(canonical.toString(),true)
    require(schema.headers.isEmpty())
    return McpForm(key,message,display,schema,formats)
}
internal data class McpRoundRequest(val connectionId:String,val method:String,val originalParams:String,val custom:Map<String,String>,val requestState:String?,val forms:List<McpForm>,val number:Int){
    init{require(method in setOf("tools/call","resources/read","prompts/get") && number in 1..3 && (forms.isNotEmpty()||requestState!=null))}
    fun responses(raw:Map<String,Pair<String,String>>):JSONObject{
        require(raw.keys==forms.map{it.key}.toSet())
        return JSONObject().apply{
            for(form in forms){
                val (decision,content)=raw.getValue(form.key)
                require(decision in setOf("accept","decline","cancel"))
                val row=JSONObject().put("action",decision)
                if(decision=="accept")row.put("content",form.checkedContent(content))
                else require(content.isBlank()){"Decline/cancel never sends content."}
                put(form.key,row)
            }
        }
    }
}
internal class McpInputRequired(val round:McpRoundRequest):IllegalStateException("MCP server requests additional reviewed input. Continue in Agents > MCP; no answer has been sent.")
internal fun parseMcpRound(connectionId:String,method:String,originalParams:String,custom:Map<String,String>,result:JSONObject,number:Int):McpRoundRequest{
    require(number in 1..3){"MCP input round limit reached. No additional request sent."}
    val state=if(result.has("requestState"))(result.get("requestState") as? String ?:error("Invalid request state")).also{require(it.length in 1..16000)} else null
    val inputs=result.optJSONObject("inputRequests")
    require(!result.has("inputRequests")||inputs!=null)
    val forms=inputs?.let{
        require(it.length() in 1..4)
        it.keys().asSequence().map{key->parseMcpForm(key,it.getJSONObject(key))}.toList()
    }.orEmpty()
    return McpRoundRequest(connectionId,method,originalParams,custom,state,forms,number)
}
