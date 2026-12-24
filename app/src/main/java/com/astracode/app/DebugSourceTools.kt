package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.WorkspaceStorage
import org.json.JSONObject

internal fun debugSourceFileName(name:String):Boolean=name.length in 4..180&&name==cleaned(name)&&
    name.matches(Regex("[A-Za-z0-9_$.+-]+\\.(?:kt|kts|java)"))&&!name.contains("..")&&!name.startsWith('.')

internal data class DebugSourceCandidate(val path:String,val packagePathMatch:Boolean)
internal data class DebugSourcePeek(val path:String,val digest:String,val line:Int,val excerpt:String,val packageMatches:Boolean)
internal fun debugSourceCandidates(frame:DebugStackFrame,known:Set<String>):List<DebugSourceCandidate>{
    val clazz=frame.binaryClass?:return emptyList()
    if(runCatching{debugClassSignature(clazz)}.isFailure)return emptyList()
    val file=frame.sourceFile?.takeIf(::debugSourceFileName)?:return emptyList()
    require(frame.sourceLine==null||frame.sourceLine in 1..1_000_000)
    val namespace=clazz.substringBeforeLast('.', "")
    val desired=(if(namespace.isBlank())"" else namespace.replace('.','/')+"/")+file
    return known.asSequence().filter{path->runCatching{
        WorkspaceSafety.validatePath(path)==path&&isAiWorkspaceTextFile(path)&&!isSigningMaterial(path)&&
            path==cleaned(path)&&path.length<=350&&path.none(Char::isISOControl)&&path.split('/').none{it.startsWith('.')||it=="build"}&&
            path.substringAfterLast('/')==file
    }.getOrDefault(false)}.map{path->DebugSourceCandidate(path,path==desired||path.endsWith("/"+desired))}
        .sortedWith(compareByDescending<DebugSourceCandidate>{it.packagePathMatch}.thenBy{it.path}).take(20).toList()
}
internal fun loadDebugSourcePeek(storage:WorkspaceStorage,frame:DebugStackFrame,candidate:DebugSourceCandidate):DebugSourcePeek{
    require(candidate in debugSourceCandidates(frame,setOf(candidate.path)))
    val line=requireNotNull(frame.sourceLine){"Debuggee did not report a source line"}
    val current=requireNotNull(projectText(storage,candidate.path)){"Saved source missing or protected"}
    val lines=current.lines();require(line in 1..lines.size){"Reported line does not exist in this saved source revision"}
    val masked=scopedMasked(candidate.path,current)
    val namespace=Regex("""(?m)^\s*package\s+([A-Za-z_][A-Za-z0-9_.]*)\s*;?\s*$""").find(masked)?.groupValues?.get(1).orEmpty()
    val expected=requireNotNull(frame.binaryClass).substringBeforeLast('.', "")
    val excerpt=(maxOf(0,line-5) until minOf(lines.size,line+4)).joinToString("\n"){index->
        (if(index+1==line)"▶ " else "  ")+(index+1)+": "+lines[index].take(220)
    }
    return DebugSourcePeek(candidate.path,contentId(current.toByteArray()),line,excerpt,namespace==expected)
}

internal const val debugBreakpointPresetsSlot="local-debug-breakpoint-presets-v1"
internal data class DebugBreakpointPreset(val packageName:String,val binaryClass:String,val line:Int,val label:String){
    init{
        checkedPackage(packageName);debugClassSignature(binaryClass)
        require(line in 1..1_000_000&&label.length in 1..80&&label==cleaned(label)&&label.none(Char::isISOControl)&&binaryClass==cleaned(binaryClass))
    }
    val id get()=contentId(listOf(packageName,binaryClass,line.toString()).joinToString("\u0000").toByteArray())
}
internal fun encodeDebugBreakpointPresets(rows:List<DebugBreakpointPreset>):Map<String,String>{
    require(rows.size<=24&&rows.map{it.id}.distinct().size==rows.size)
    return rows.associate{row->row.id to JSONObject().put("package",row.packageName).put("class",row.binaryClass).put("line",row.line).put("label",row.label).toString()}
}
internal fun decodeDebugBreakpointPresets(data:Map<String,String>):List<DebugBreakpointPreset>{
    require(data.size<=24)
    return data.map{(key,value)->
        require(value.length<=1500)
        val obj=JSONObject(value);require(obj.keys().asSequence().toSet()==setOf("package","class","line","label"))
        DebugBreakpointPreset(obj.getString("package"),obj.getString("class"),obj.getInt("line"),obj.getString("label")).also{require(it.id==key)}
    }.sortedWith(compareBy<DebugBreakpointPreset>{it.packageName}.thenBy{it.binaryClass}.thenBy{it.line})
}
internal fun updateDebugBreakpointPresets(rows:List<DebugBreakpointPreset>,preset:DebugBreakpointPreset):List<DebugBreakpointPreset>{
    val result=rows.filter{it.id!=preset.id}+preset
    require(result.size<=24){"Remove a saved preset before adding another (24 maximum)"}
    return result
}
