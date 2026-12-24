package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import org.json.JSONArray
import org.json.JSONObject

private const val FILE_RENAME_SLOT="batch-prefix-rename-v1"
internal data class BatchRenameStep(val from:String,val to:String,val sha:String)
internal data class BatchRenameResult(val success:Boolean,val moved:List<Pair<String,String>>,val message:String)
internal fun reviewBatchPrefixRename(paths:Set<String>,prefix:String):List<Pair<String,String>>{
    require(prefix.matches(Regex("[A-Za-z0-9_-]{1,24}"))){"Use a safe prefix (1–24 letters, digits, underscore or hyphen)"}
    // Existing review rejects reserved paths and overlapping selections.
    reviewAdvancedBatch(paths,"","delete")
    val plan=paths.sorted().map{path->
        require(!isSigningMaterial(path)&&!path.substringAfterLast('/').startsWith('.')){"Protected files are not batch-renamed"}
        val parent=path.substringBeforeLast('/',"")
        val name=prefix+path.substringAfterLast('/')
        require(name.length<=180&&name.none(Char::isISOControl))
        val target=if(parent.isBlank())name else "$parent/$name"
        require(WorkspaceSafety.validatePath(target)==target&&!WorkspaceSafety.isReservedPath(target)&&!isSigningMaterial(target))
        path to target
    }
    require(plan.map{it.second.lowercase()}.distinct().size==plan.size)
    require(plan.none{pair->pair.second.lowercase() in paths.map{it.lowercase()}}){"Rename targets overlap selected paths"}
    return plan
}
private fun renameFingerprint(storage:WorkspaceStorage,path:String):String{
    val entry=requireNotNull(findWorkspaceEntry(storage,path)){"Source no longer exists: "+path}
    require(entry.type==FileEntryType.FILE&&entry.sizeBytes in 0..32L*1024*1024){"Batch rename supports bounded regular files only"}
    val data=storage.readBytes(path)
    require(data.size.toLong()==entry.sizeBytes){"File changed during verification"}
    return contentId(data)
}
internal fun pendingBatchRename(records:ProjectRecords):List<BatchRenameStep>{
    val raw=records.read(FILE_RENAME_SLOT)["plan"]?:return emptyList()
    val a=JSONArray(raw);require(a.length() in 1..24)
    return List(a.length()){i->
        val row=a.getJSONObject(i)
        BatchRenameStep(row.getString("from"),row.getString("to"),row.getString("sha")).also{
            require(it.sha.matches(Regex("[a-f0-9]{64}"))&&it.from!=it.to&&
                listOf(it.from,it.to).all{path->WorkspaceSafety.validatePath(path)==path&&!WorkspaceSafety.isReservedPath(path)&&!isSigningMaterial(path)})
        }
    }.also{steps->
        require(steps.map{it.from}.distinct().size==steps.size&&steps.map{it.to}.distinct().size==steps.size&&steps.none{s->steps.any{it.from==s.to}})
    }
}
private fun saveRenamePlan(records:ProjectRecords,steps:List<BatchRenameStep>){
    records.save(FILE_RENAME_SLOT,mapOf("plan" to JSONArray(steps.map{JSONObject().put("from",it.from).put("to",it.to).put("sha",it.sha)}).toString()))
}
/** Restore exact unchanged moved bytes only. Conflicts retain the journal for manual review. */
internal fun rollbackReviewedBatchRename(storage:WorkspaceStorage,records:ProjectRecords):BatchRenameResult{
    val steps=pendingBatchRename(records)
    if(steps.isEmpty())return BatchRenameResult(true,emptyList(),"No pending rename")
    val restored=mutableListOf<Pair<String,String>>()
    val unresolved=mutableListOf<String>()
    steps.asReversed().forEach{s->
        try{
            val from=storage.exists(s.from);val to=storage.exists(s.to)
            when{
                from&&!to->require(renameFingerprint(storage,s.from)==s.sha){"Original content changed"}
                !from&&to->{
                    require(renameFingerprint(storage,s.to)==s.sha){"Renamed content changed"}
                    storage.move(s.to,s.from,replaceExisting=false)
                    require(storage.exists(s.from)&&!storage.exists(s.to)&&renameFingerprint(storage,s.from)==s.sha)
                    restored+=s.to to s.from
                }
                else->error("Conflicting file state")
            }
        }catch(_:Exception){unresolved+=s.from}
    }
    val success=unresolved.isEmpty()
    return BatchRenameResult(success,restored,if(success)"Verified rename rollback complete" else "Rename journal retained; manual recovery required: "+unresolved.joinToString())
}
internal fun applyReviewedBatchRename(storage:WorkspaceStorage,records:ProjectRecords,paths:Set<String>,prefix:String):BatchRenameResult{
    require(pendingBatchRename(records).isEmpty()){"Recover the previous batch rename first"}
    val plan=reviewBatchPrefixRename(paths,prefix)
    require(plan.sumOf{(from,_)->val e=requireNotNull(findWorkspaceEntry(storage,from));require(e.type==FileEntryType.FILE&&e.sizeBytes in 0..32L*1024*1024);e.sizeBytes}<=128L*1024*1024){"Selection exceeds 128 MiB"}
    val steps=plan.map{(from,to)->
        require(!storage.exists(to)){"Destination exists: "+to}
        BatchRenameStep(from,to,renameFingerprint(storage,from))
    }
    saveRenamePlan(records,steps)
    try{
        steps.forEach{s->
            require(renameFingerprint(storage,s.from)==s.sha&&!storage.exists(s.to)){"Source or destination changed"}
            storage.move(s.from,s.to,replaceExisting=false)
            require(storage.exists(s.to)&&!storage.exists(s.from)&&renameFingerprint(storage,s.to)==s.sha)
        }
        return BatchRenameResult(true,plan,"Verified batch rename complete")
    }catch(error:Exception){
        val restored=runCatching{rollbackReviewedBatchRename(storage,records)}.getOrNull()
        val remaining=steps.mapNotNull{s->
            if(runCatching{!storage.exists(s.from)&&storage.exists(s.to)&&renameFingerprint(storage,s.to)==s.sha}.getOrDefault(false))s.from to s.to else null
        }
        return BatchRenameResult(false,remaining,if(restored?.success==true)"Batch failed and verified rollback restored originals" else "Batch failed; journal retained. Review recovery before more renames.")
    }
}

internal fun acknowledgeBatchRename(records:ProjectRecords){records.save(FILE_RENAME_SLOT,emptyMap())}
