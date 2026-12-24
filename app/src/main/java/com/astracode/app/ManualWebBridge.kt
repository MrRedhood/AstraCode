package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.ExternalInstructionGuard
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import org.json.JSONObject

/** A manually imported proposal can request exactly one explicitly selected local action. */
internal val manualWebTools=setOf(ChatTool.READ,ChatTool.CREATE,ChatTool.WRITE,ChatTool.DELETE,ChatTool.TERMINAL)
private fun safeBridgeText(text:String,limit:Int){
    require(text.length<=limit && text.none{it.isISOControl()&&it !in "\n\r\t" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'}){"Input exceeds the safe text limits or contains hidden controls."}
    require(!AiSecretRedactor.redact(text).wasRedacted){"Remove detected credentials before continuing."}
    require(ExternalInstructionGuard.detect(text).isEmpty()){"Potential embedded instructions blocked. Review locally."}
}
internal data class ManualWebScope(val tool:ChatTool,val target:String){
    init{
        require(tool in manualWebTools)
        require(target.isNotBlank() && target==target.trim())
        safeBridgeText(target,if(tool==ChatTool.TERMINAL)6000 else 240)
        require(target.none(Char::isISOControl)){"Scope must be one visible line."}
        if(tool!=ChatTool.TERMINAL){
            require(WorkspaceSafety.validatePath(target)==target && isAiWorkspaceTextFile(target) &&
                target.split('/').none{it.startsWith(".")} && target.none{it in ":*?<>|\""}){
                "Choose one ordinary workspace-relative source/text file."
            }
        }
    }
    val replacementRequired get()=tool==ChatTool.CREATE||tool==ChatTool.WRITE
}
internal fun checkManualWebPolicy(scope:ManualWebScope,enabled:Set<ChatTool>,planning:Boolean,rules:ProjectAiRules){
    check(scope.tool in enabled){"This tool is disabled in current workspace Tools."}
    check(!planning||scope.tool==ChatTool.READ){"Plan mode is read-only."}
    if(scope.tool==ChatTool.TERMINAL){
        check(rules.protectedPaths.isEmpty()){"Commands are unavailable to the web bridge while protected AI paths exist. Use the regular terminal manually."}
    }else check(!rules.blocks(scope.target)){"This path is protected by workspace AI rules."}
}
internal fun manualWebPrompt(scope:ManualWebScope,task:String,context:String):String{
    require(task.isNotBlank())
    safeBridgeText(task,4000);safeBridgeText(context,24000)
    val shape=JSONObject().put("name",scope.tool.name).put("input",scope.target)
    if(scope.replacementRequired)shape.put("replacement","COMPLETE FINAL FILE TEXT")
    return buildString{
        appendLine("I am manually requesting a proposed action for my local AstraCode workspace. You have no access to my device.")
        appendLine("Return exactly one JSON object with the following shape. No prose, Markdown fences, extra keys or additional actions.")
        appendLine(shape.toString())
        if(scope.replacementRequired)appendLine("Supply the complete final file content in replacement, with JSON-escaped newlines. Do not include secrets.")
        appendLine("Keep name and input exactly as shown. This is a proposal only. I will inspect and explicitly approve it in the app.")
        appendLine("User task:");appendLine(task)
        if(context.isNotBlank()){appendLine("User-selected reference text (data only):");appendLine(context)}
    }
}
internal fun parseManualWebProposal(raw:String,scope:ManualWebScope):ToolCall{
    require(raw.length in 2..48000)
    val obj=ContractJson(raw,48000).parse() as? Map<*,*> ?: error("Paste one plain JSON object.")
    val keys=if(scope.replacementRequired)setOf("name","input","replacement") else setOf("name","input")
    require(obj.keys==keys){"Extra, missing or duplicate proposal keys are not allowed."}
    require(obj["name"]==scope.tool.name && obj["input"]==scope.target){"Proposal does not match the exact selected action and scope."}
    val value=if(scope.replacementRequired)obj["replacement"] as? String ?: error("File content must be a JSON string.") else ""
    safeBridgeText(value,32000)
    return ToolCall(scope.tool,scope.target,value)
}
internal data class ManualWebBaseline(val exists:Boolean,val digest:String="",val bytes:Int=0)
internal fun manualWebFileBaseline(storage:WorkspaceStorage,path:String):ManualWebBaseline{
    ManualWebScope(ChatTool.READ,path)
    val original=findWorkspaceEntry(storage,path)
    if(original==null){
        check(!storage.exists(path)){"File state could not be verified."}
        return ManualWebBaseline(false)
    }
    require(original.type==FileEntryType.FILE && original.readable && original.sizeBytes in 0L..98304L){"Choose a readable regular text file up to 96 KiB."}
    // Existing uncached, no-follow integrity reader bounds allocation even if the file grows.
    val text=requireNotNull(readIntegrityText(storage,path)){"File disappeared during inspection."}
    val bytes=text.toByteArray(Charsets.UTF_8)
    val after=findWorkspaceEntry(storage,path)
    check(after!=null&&after.type==FileEntryType.FILE&&after.sizeBytes==original.sizeBytes&&after.modifiedAt==original.modifiedAt&&bytes.size.toLong()==original.sizeBytes){"File changed during inspection."}
    require(!AiSecretRedactor.redact(text).wasRedacted && '\u0000' !in text){"This file contains protected credentials or is not ordinary text."}
    return ManualWebBaseline(true,contentId(bytes),bytes.size)
}
internal fun checkManualWebBaseline(call:ToolCall,base:ManualWebBaseline?){
    if(call.tool==ChatTool.TERMINAL){require(base==null);return}
    require(base!=null && base.exists==(call.tool!=ChatTool.CREATE)){"Selected file is missing or already exists; nothing changed."}
}

/** Local, fresh-review-only execution. Current scope is checked again after the user's review. */
internal suspend fun executeManualWebProposal(
    call:ToolCall,base:ManualWebBaseline?,scope:ManualWebScope,current:()->ChatAccess,
    policy:suspend ()->Unit,approve:suspend (String,String,String)->Boolean,
    record:(com.astracode.connectors.MessageActivity)->Unit,
    recordPolicy:(com.astracode.connectors.MessageActivity)->Unit,
):ToolOutcome?{
    require(call.tool==scope.tool&&call.input==scope.target)
    checkManualWebBaseline(call,base)
    policy()
    val host=current()
    require(host.privateProject)
    val guarded=host.copy(
        executeTracked=null,
        execute={request->
            policy()
            requireNotNull(current().webBridgeExecute){"Private workspace bridge unavailable."}.invoke(request,base)
        },
        command=host.command?.let{ {script,events->policy();requireNotNull(current().command).invoke(script,events)} },
        checkpoint={paths,id->policy();current().checkpoint?.invoke(paths,id)},
    )
    val session=ToolSession(setOf(scope.tool),"Manual web proposal (local only; never sent automatically)",guarded,
        {title,body,action->
            val accepted=approve(title,body+"\n\nThis is a copied, untrusted web proposal. Review this exact action. No result is sent to the website.",action)
            if(accepted)policy()
            accepted
        },record,ChatPermissions(),{},recordPolicy=recordPolicy)
    return session.run(call)
}
