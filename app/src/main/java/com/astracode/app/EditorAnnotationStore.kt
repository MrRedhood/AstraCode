package com.astracode.app

import org.json.JSONObject
import java.util.UUID

internal data class EditorAnnotation(val id:String,val path:String,val line:Int,val kind:String,val text:String,val sourceHash:String) {
    init{
        require(id.matches(Regex("[a-f0-9-]{36}"))&&path.length in 1..300&&line in 1..1000000)
        com.astracode.app.storage.WorkspaceSafety.validatePath(path)
        require(isAiWorkspaceTextFile(path))
        require(kind in setOf("Note","Bookmark","TODO")&&text.length<=600&&text.none{it=='\u0000'||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'})
        require(text==cleaned(text)){"Remove credential-like text from the annotation"}
        require(kind=="Bookmark"||text.isNotBlank())
        require(sourceHash.matches(Regex("[0-9a-f]{64}")))
    }
    fun json():String=JSONObject().put("path",path).put("line",line).put("kind",kind).put("text",text).put("sourceHash",sourceHash).toString()
    companion object{
        fun parse(id:String,raw:String):EditorAnnotation{
            require(raw.length<=4096)
            val value=ContractJson(raw,4096).parse() as? Map<*,*>?:error("Invalid annotation")
            require(value.keys==setOf("path","line","kind","text","sourceHash"))
            return EditorAnnotation(id,value["path"] as String,(value["line"] as java.math.BigDecimal).intValueExact(),
                value["kind"] as String,value["text"] as String,value["sourceHash"] as String)
        }
    }
    fun matches(source:String)=sourceHash==contentId(source.toByteArray())
}
internal object EditorAnnotationStore{
    private const val SLOT="editor-annotations"
    @Synchronized fun all(records:ProjectRecords):List<EditorAnnotation>{
        val raw=records.read(SLOT)
        require(raw.size<=120)
        return raw.entries.map{EditorAnnotation.parse(it.key,it.value)}.sortedWith(compareBy<EditorAnnotation>{it.path}.thenBy{it.line})
    }
    @Synchronized fun add(records:ProjectRecords,path:String,line:Int,source:String,kind:String,text:String):EditorAnnotation{
        require(source.length<=524288&&line in 1..source.lines().size)
        val notes=all(records)
        require(notes.size<120){"Annotation limit reached; remove an old note"}
        val item=EditorAnnotation(UUID.randomUUID().toString(),path,line,kind,text,contentId(source.toByteArray()))
        records.save(SLOT,(notes+item).associate{it.id to it.json()});return item
    }
    @Synchronized fun remove(records:ProjectRecords,id:String){
        val entries=all(records)
        require(entries.any{it.id==id})
        records.save(SLOT,entries.filterNot{it.id==id}.associate{it.id to it.json()})
    }
    @Synchronized fun reanchor(records:ProjectRecords,id:String,path:String,line:Int,source:String){
        require(source.length<=524288&&line in 1..source.lines().size)
        val entries=all(records)
        val old=entries.singleOrNull{it.id==id&&it.path==path}?:error("Annotation no longer exists")
        val updated=old.copy(line=line,sourceHash=contentId(source.toByteArray()))
        records.save(SLOT,entries.map{if(it.id==id)updated else it}.associate{it.id to it.json()})
    }
}
