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
internal data class SmartTabSession(val paths:List<String>,val active:String?,val metadata:SmartTabMetadata){
    init{
        require(paths.size in 1..25&&paths.distinct().size==paths.size&&paths.all{it.length in 1..300})
        paths.forEach{com.astracode.app.storage.WorkspaceSafety.validatePath(it)}
        require(active==null||active in paths)
        require(metadata.pinned.all{it in paths}&&metadata.groups.keys.all{it in paths})
        metadata.groups.forEach{(path,group)->require(group.isNotBlank());metadata.group(path,group)}
    }
    fun json():String=JSONObject().put("paths",JSONArray(paths)).put("active",active?:JSONObject.NULL)
        .put("pinned",JSONArray(metadata.pinned.toList())).put("groups",JSONObject(metadata.groups)).toString()
    companion object{
        fun parse(raw:String):SmartTabSession{
            require(raw.length<=20000)
            val value=ContractJson(raw,20000).parse() as? Map<*,*>?:error("Invalid tab session")
            require(value.keys==setOf("paths","active","pinned","groups"))
            val paths=(value["paths"] as? List<*>)?.map{it as? String?:error("Invalid tab path")}?:error("Invalid paths")
            val pinned=(value["pinned"] as? List<*>)?.map{it as? String?:error("Invalid pin")}?:error("Invalid pinned tabs")
            require(pinned.distinct().size==pinned.size)
            val groups=(value["groups"] as? Map<*,*>)?.entries?.associate{(key,v)->(key as? String?:error("Invalid group path")) to (v as? String?:error("Invalid group label"))}
                ?:error("Invalid tab groups")
            val active=value["active"]?.let{it as? String?:error("Invalid active tab")}
            return SmartTabSession(paths,active,SmartTabMetadata(pinned.toSet(),groups))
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
