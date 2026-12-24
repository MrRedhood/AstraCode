package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

internal data class SmartTabMetadata(val pinned:Set<String> = emptySet(),val groups:Map<String,String> = emptyMap()) {
    fun pin(path:String)=copy(pinned=if(path in pinned)pinned-path else pinned+path)
    fun group(path:String,name:String):SmartTabMetadata{
        require(name.length<=24&&name.none{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'})
        return copy(groups=if(name.isBlank())groups-path else groups+(path to name.trim()))
    }
    fun label(path:String):String=(if(path in pinned)"📌 " else "")+(groups[path]?.let{"[$it] "}?:"")
    fun limited(paths:List<String>)=copy(pinned=pinned.intersect(paths.toSet()),groups=groups.filterKeys{it in paths})
    fun rewrite(transform:(String)->String)=SmartTabMetadata(pinned.map(transform).toSet(),groups.entries.associate{transform(it.key) to it.value})
}
internal data class SmartTabCaret(val offset:Int,val digest:String){
    init{require(offset in 0..2_000_000 && digest.matches(Regex("[0-9a-fA-F]{64}")))}
}
internal fun smartTabCaret(path:String,offset:Int,text:String):SourceJump {
    val position=offset.coerceIn(0,text.length)
    val line=text.take(position).count{it=='\n'}+1
    val previous=if(position==0)-1 else text.lastIndexOf('\n',position-1)
    return SourceJump(path,line,position-previous)
}
internal fun currentSmartTabCaret(saved:SmartTabCaret,text:String):Int?=
    saved.offset.takeIf{it<=text.length && contentId(text.toByteArray(Charsets.UTF_8)).equals(saved.digest,true)}

internal data class SmartTabSession(val paths:List<String>,val active:String?,val metadata:SmartTabMetadata,val carets:Map<String,SmartTabCaret> = emptyMap()){
    init{
        require(paths.size in 1..25&&paths.distinct().size==paths.size&&paths.all{it.length in 1..300})
        paths.forEach{com.astracode.app.storage.WorkspaceSafety.validatePath(it)}
        require(active==null||active in paths)
        require(carets.keys.all{it in paths})
        require(metadata.pinned.all{it in paths}&&metadata.groups.keys.all{it in paths})
        metadata.groups.forEach{(path,group)->require(group.isNotBlank());metadata.group(path,group)}
    }
    fun json():String=JSONObject().put("paths",JSONArray(paths)).put("active",active?:JSONObject.NULL)
        .put("pinned",JSONArray(metadata.pinned.toList())).put("groups",JSONObject(metadata.groups))
        .put("carets",JSONObject().apply{carets.forEach{(path,caret)->put(path,JSONObject().put("offset",caret.offset).put("digest",caret.digest))}}).toString()
    companion object{
        fun parse(raw:String):SmartTabSession{
            require(raw.length<=48000)
            val value=ContractJson(raw,48000).parse() as? Map<*,*>?:error("Invalid tab session")
            require(value.keys==setOf("paths","active","pinned","groups")||value.keys==setOf("paths","active","pinned","groups","carets"))
            val paths=(value["paths"] as? List<*>)?.map{it as? String?:error("Invalid tab path")}?:error("Invalid paths")
            val pinned=(value["pinned"] as? List<*>)?.map{it as? String?:error("Invalid pin")}?:error("Invalid pinned tabs")
            require(pinned.distinct().size==pinned.size)
            val groups=(value["groups"] as? Map<*,*>)?.entries?.associate{(key,v)->(key as? String?:error("Invalid group path")) to (v as? String?:error("Invalid group label"))}
                ?:error("Invalid tab groups")
            val active=value["active"]?.let{it as? String?:error("Invalid active tab")}
            val carets=(value["carets"] as? Map<*,*>)?.entries?.associate{(key,item)->
                val path=key as? String?:error("Invalid caret path")
                val row=item as? Map<*,*>?:error("Invalid caret")
                require(row.keys==setOf("offset","digest"))
                path to SmartTabCaret((row["offset"] as? java.math.BigDecimal)?.intValueExact()?:error("Invalid offset"),row["digest"] as? String?:error("Invalid digest"))
            }?:if("carets" in value)error("Invalid carets")else emptyMap()
            return SmartTabSession(paths,active,SmartTabMetadata(pinned.toSet(),groups),carets)
        }
    }
}
internal object SmartTabStore{
    fun save(records:ProjectRecords,session:SmartTabSession){records.save("smart-tabs",mapOf("session" to session.json()))}
    fun read(records:ProjectRecords)=records.read("smart-tabs")["session"]?.let{SmartTabSession.parse(it)}
}
internal data class SmartTabActions(
    val metadata:SmartTabMetadata,
    val pin:(String)->Unit,
    val group:(String,String)->Unit,
    val move:(String,Int)->Unit,
    val groupTogether:()->Unit,
    val save:()->Unit,
    val restore:()->Unit,
)
