package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ActivityKind
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*
import java.util.UUID

/** A selected token is a lexical observation from a specific indexed source,
 * not an assertion of compiler resolution or runtime call ownership. */
internal data class ScopedSourceReceipt(
    val path:String,val digest:String,val name:String,val line:Int,val column:Int,val confidence:String,
    val excerpt:String
)
internal fun scopedReferenceFamily(path:String)=when(scopedLanguage(path)){
    "kt"->"Kotlin"
    "java"->"Java"
    "js","mjs","cjs","jsx"->"JavaScript"
    "ts","tsx"->"TypeScript"
    "py"->"Python"
    else->null
}
internal fun inspectScopedSource(
    storage:WorkspaceStorage,path:String,expectedDigest:String,name:String,line:Int,column:Int,confidence:String
):ScopedSourceReceipt{
    require(WorkspaceSafety.validatePath(path)==path&&!isSigningMaterial(path)&&isAiWorkspaceTextFile(path)&&scopedReferenceFamily(path)!=null)
    require(name.matches(Regex("[A-Za-z_$][A-Za-z0-9_$]{0,179}"))&&line>0&&column>0)
    val source=requireNotNull(projectText(storage,path)){"Saved indexed source is unavailable"}
    require(contentId(source.toByteArray())==expectedDigest){"Saved source changed. Refresh the project symbol index."}
    val lines=source.lines()
    val actual=lines.getOrNull(line-1)?:error("Indexed line is no longer available")
    val masked=scopedMasked(path,source).lines().getOrNull(line-1)?:error("Indexed line is no longer available")
    val start=column-1
    require(start<=actual.length-name.length&&actual.substring(start,start+name.length)==name&&
        start<=masked.length-name.length&&masked.substring(start,start+name.length)==name){"Indexed token no longer matches this location."}
    fun identifierChar(ch:Char?)=ch!=null&&(ch.isLetterOrDigit()||ch=='_'||ch=='$')
    require(!identifierChar(masked.getOrNull(start-1))&&!identifierChar(masked.getOrNull(start+name.length))){"Selected location is not a complete identifier token."}
    val first=(line-3).coerceAtLeast(1);val last=(line+3).coerceAtMost(lines.size)
    val excerpt=(first..last).joinToString("\n"){n->
        val body=lines[n-1]
        // Include the selected token even when it is far across a long source line.
        val windowStart=if(n==line)(start-70).coerceAtLeast(0) else 0
        val window=body.drop(windowStart).take(220)
        val prefix=if(windowStart>0)"…" else ""
        val suffix=if(body.length>windowStart+window.length)"…" else ""
        (if(n==line)"▶ " else "  ")+n+": "+prefix+window+suffix
    }
    return ScopedSourceReceipt(path,expectedDigest,name,line,column,confidence,excerpt)
}
internal fun scopeReceiptCurrent(storage:WorkspaceStorage,receipt:ScopedSourceReceipt):Boolean=
    runCatching{inspectScopedSource(storage,receipt.path,receipt.digest,receipt.name,receipt.line,receipt.column,receipt.confidence)==receipt}.getOrDefault(false)

internal data class LocalRenameTarget(val name:String,val line:Int,val column:Int,val tokenStart:Int)
internal data class LocalRenameOccurrence(val line:Int,val column:Int,val start:Int,val end:Int,val declaration:Boolean,val excerpt:String)
internal data class LocalRenamePlan(
    val target:LocalRenameTarget,val nextName:String,val sourceDigest:String,val edit:Revision,
    val occurrences:List<LocalRenameOccurrence>
)
internal data class AppliedLocalRename(val plan:LocalRenamePlan,val checkpointId:String)

private val localBareIdentifier=Regex("[A-Za-z][A-Za-z0-9_]{0,63}|_[A-Za-z0-9_]{1,63}")
private val localReservedKotlin=setOf(
    "as","as?","break","class","continue","do","else","false","for","fun","if","in","!in","interface","is","!is","null",
    "object","package","return","super","this","throw","true","try","typealias","typeof","val","var","when","while",
    "by","catch","constructor","delegate","dynamic","field","file","finally","get","import","init","param","property","receiver",
    "set","setparam","value","where","actual","abstract","annotation","companion","const","context","crossinline","data","enum",
    "expect","external","final","infix","inline","inner","internal","lateinit","noinline","open","operator","out","override",
    "private","protected","public","reified","sealed","suspend","tailrec","vararg","it"
)
private fun localRenameIdentifier(name:String)=localBareIdentifier.matches(name)&&name !in localReservedKotlin&&name.any{it.isLetterOrDigit()}
private fun localRenamePath(path:String):Boolean=runCatching{
    WorkspaceSafety.validatePath(path)==path&&path.endsWith(".kt")&&isAiWorkspaceTextFile(path)&&!isSigningMaterial(path)&&
        path.split('/').none{it.startsWith('.')||it in setOf("build","node_modules","dist","vendor","credentials","secrets")}&&path==cleaned(path)
}.getOrDefault(false)
internal fun localRenameTargets(tree:LocalStructure.Tree):List<LocalRenameTarget>{
    if(!tree.valid||!localRenamePath(tree.path))return emptyList()
    val functionBodies=tree.declarations.filter{it.kind=="fun"}.mapNotNull{it.body}.toSet()
    return tree.declarations.asSequence().filter{it.kind=="val"&&tree.tokens[it.index].group in functionBodies&&localRenameIdentifier(it.name)}
        .mapNotNull{declaration->
            val token=tree.tokens.getOrNull(declaration.index+1)?.takeIf{it.text==declaration.name&&it.kind=="id"}?:return@mapNotNull null
            val line=tree.lineAt(token.start);val column=token.start-tree.source.lastIndexOf('\n',token.start-1)
            LocalRenameTarget(declaration.name,line,column,token.start)
        }.take(100).toList()
}

/** Intentionally conservative subset: direct Kotlin immutable locals with an
 * isolated val header and simple same-function read tokens, no shadowing,
 * interpolation, quoted identifiers, nested blocks or ambiguous type uses.
 * The existing rename engine must independently produce precisely the same edits. */
internal fun planCheckedLocalRename(path:String,source:String,target:LocalRenameTarget,newName:String):LocalRenamePlan{
    require(localRenamePath(path)&&source.length<=LocalStructure.MAX_SOURCE&&source.toByteArray().size<=524288&&source==cleaned(source))
    require('\r' !in source&&source.none{it.code==96}){"Use regular LF Kotlin source without quoted identifiers for this bounded refactor."}
    require(localRenameIdentifier(newName)&&newName!=target.name){"Choose a novel non-keyword Kotlin identifier."}
    val tree=LocalStructure.parse(path,source)
    require(tree.valid&&target in localRenameTargets(tree)){"Select one current direct immutable Kotlin local declaration."}
    require(tree.tokens.none{it.kind=="id"&&it.text==newName}){"New identifier already occurs in saved code; use semantic refactoring."}
    val declaration=tree.declarations.singleOrNull{it.kind=="val"&&it.name==target.name&&tree.tokens.getOrNull(it.index+1)?.start==target.tokenStart}
        ?:error("The selected declaration is ambiguous.")
    val valToken=tree.tokens[declaration.index]
    val nameToken=tree.tokens[declaration.index+1]
    val body=valToken.group
    // Require the val statement to begin its own source line; this avoids
    // one-line mixed declarations and annotations/local getter edge cases.
    val lineStart=source.lastIndexOf('\n',valToken.start-1)+1
    val lineEnd=source.indexOf('\n',valToken.end).let{if(it<0)source.length else it}
    require(source.substring(lineStart,valToken.start).all{it==' '||it=='\t'}){"Place the val on its own source line before local rename."}
    val header=tree.tokens.drop(declaration.index).takeWhile{it.start<lineEnd}
    require(header.size>=4&&header[0]==valToken&&header[1]==nameToken&&header[2].text=="="&&header.count{it.text=="="}==1&&
        header.none{it.text in setOf(";","{","}","by","get","set",":","@",",","[","]")}){"Only an isolated untyped val with a simple single-line initializer is supported."}
    val initializer=header.drop(3)
    require(initializer.isNotEmpty()&&initializer.all{
        (it.kind in setOf("number","string")&&'$' !in it.text)||
        it.text in setOf("true","false","null","(",")","+","-","*","%")
    }&&initializer.last().text !in setOf("(","+","-","*","%")){"The initializer needs a compiler-aware refactor. Use a literal or simple literal-only expression."}
    // Require no additional same-name identifiers anywhere outside the proven
    // declaration body; this also refuses old-name parameters and outer symbols.
    val tokens=tree.tokens.withIndex().filter{it.value.kind=="id"&&it.value.text==target.name}
    require(tokens.size in 1..120){"Rename is limited to 120 observed local name tokens."}
    val region=tree.nodes[body]
    require(tokens.all{it.value.start>region.start&&it.value.end<region.end}){"Same-name identifier outside the direct function scope; semantic refactoring is required."}
    require(tokens.firstOrNull()?.value==nameToken&&tokens.drop(1).all{it.value.start>=lineEnd}){"Initializer/self-reference or prior use makes this rename ambiguous."}
    val occurrenceRows=mutableListOf<LocalRenameOccurrence>()
    for((index,token) in tokens){
        val line=tree.lineAt(token.start)
        val start=source.lastIndexOf('\n',token.start-1)+1
        val end=source.indexOf('\n',token.end).let{if(it<0)source.length else it}
        val declarationName=token.start==target.tokenStart
        if(!declarationName){
            val previous=tree.tokens.getOrNull(index-1)
            val next=tree.tokens.getOrNull(index+1)
            val sameLineBefore=previous?.takeIf{it.start>=start}?.text
            val sameLineAfter=next?.takeIf{it.start<end}?.text
            // Deliberately restrict to unambiguous read-like positions. A
            // callable/name/type/member/label/named-argument use needs semantics.
            require(sameLineBefore in setOf("(","[",",","=","return","throw","+","-","*","%","!","&&","||","==","!=","<=",">=")||
                (sameLineBefore==null&&sameLineAfter==".")){"Use on line $line needs semantic refactoring."}
            require(sameLineAfter !in setOf("(","=","+=","-=","*=","/=","%=","++","--",":","::","@","<",">","?")){"Callable, type, assignment or label on line $line is unsupported."}
            val lineTokens=tree.tokens.asSequence().filter{it.start>=start&&it.start<end}.map{it.text}.toList()
            require(lineTokens.none{it in setOf("is","!is","as","class","interface","typealias","fun","@","::",":","<",">","->","by")}){"Possible type, label or nested declaration on line $line."}
        }
        val relative=token.start-start
        val crop=(relative-70).coerceAtLeast(0)
        val excerpt=(if(crop>0)"…" else "")+source.substring(start,end).drop(crop).take(220)
        occurrenceRows+=LocalRenameOccurrence(line,relative+1,token.start,token.end,declarationName,excerpt)
    }
    // Existing parser refuses nested blocks, member/label references, quoted
    // identifiers, templates and lexical ambiguity. A second explicit edit
    // calculation must agree exactly; no broad string replacement.
    val computed=LocalStructure.renameLocal(tree,target.name,newName)
    var exact=source
    tokens.asReversed().forEach{(_,token)->exact=exact.replaceRange(token.start,token.end,newName)}
    check(computed==exact&&computed!=source){"Rename engine and reviewed token set differ."}
    require(computed==cleaned(computed)&&computed.toByteArray().size<=524288)
    return LocalRenamePlan(target,newName,contentId(source.toByteArray()),Revision(path,source,computed),occurrenceRows)
}

/** Same shared workspace queue and verified journal as reviewed source tools.
 * Do not replace the previous checkpoint on refusal or a clean failed write. */
internal suspend fun DevelopmentRun.applyCheckedLocalRename(plan:LocalRenamePlan):AppliedLocalRename{
    require(latest?.invoke()?.privateProject==true){"Use a private project"}
    check(preview.isEmpty()){"Review or discard the existing source preview first."}
    authorize(ChatTool.WRITE,"Apply the reviewed Kotlin local rename in "+plan.edit.path)
    val tokenSummary=plan.occurrences.joinToString(", "){row->"${row.line}:${row.column}"}
    check(gate.review("Apply checked local rename?",plan.edit.path+"\n"+plan.target.name+" → "+plan.nextName+"\n"+plan.occurrences.size+
        " exact lexical tokens in one saved file. Every changed line:column:\n"+tokenSummary+
        "\n\nBounded source diff excerpt:\n"+plan.edit.diff()+
        "\nReplace the previous Source tools undo checkpoint with this file's snapshot. Run the compiler/tests after this operation.","Apply rename"))
    val checkpointId=UUID.randomUUID().toString()
    withGuardedLocalMutation {
        check(preview.isEmpty()){"Review or discard the existing source preview first."}
        require(ChatTool.WRITE in enabled()&&ChatTool.READ in enabled()){"Read/write permission changed. Review again."}
        val before=withContext(Dispatchers.IO){requireNotNull(projectText(storage,plan.edit.path))}
        val current=withContext(Dispatchers.Default){planCheckedLocalRename(plan.edit.path,before,plan.target,plan.nextName)}
        check(current==plan){"Saved source or token evidence changed after review. Make a fresh preview."}
        withContext(NonCancellable+Dispatchers.IO){
            WorkspaceSafety.withPathLocks(storage,listOf(plan.edit.path)){
                ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(plan.edit.path))
                check(projectText(storage,plan.edit.path)==plan.edit.before){"Saved source changed after review."}
                check(records.read("pending").isEmpty()){"Recover interrupted edits first."}
                val previous=records.read("checkpoint")
                records.save("checkpoint",mapOf(plan.edit.path to requireNotNull(plan.edit.before),"@paths" to plan.edit.path,
                    "@time" to System.currentTimeMillis().toString(),"@turn" to checkpointId))
                try{
                    ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(plan.edit.path))
                    applyRevisions(storage,records,listOf(plan.edit))
                }catch(error:Exception){
                    runCatching{if(records.read("pending").isEmpty())records.save("checkpoint",previous)}.exceptionOrNull()?.let(error::addSuppressed)
                    throw error
                }
            }
        }
        refresh(mapOf(plan.edit.path to ActivityKind.EDITED))
    }
    event("Applied reviewed local rename in "+plan.edit.path)
    inspect()
    return AppliedLocalRename(plan,checkpointId)
}
internal suspend fun DevelopmentRun.undoCheckedLocalRename(receipt:AppliedLocalRename){
    val edit=receipt.plan.edit.reverse()
    authorize(ChatTool.WRITE,"Restore the exact original saved file after reviewed rename: "+edit.path)
    check(gate.review("Undo checked local rename?",edit.path+"\nRestore "+receipt.plan.occurrences.size+
        " exact tokens from "+receipt.plan.nextName+" to "+receipt.plan.target.name+" in this file only.\n"+
        edit.diff()+"\nRestores only the still-current result of this rename; later edits are not overwritten.","Undo rename"))
    withGuardedLocalMutation{
        check(preview.isEmpty()){"Review or discard the existing source preview first."}
        require(ChatTool.WRITE in enabled()&&ChatTool.READ in enabled()){"Read/write permission changed. Review again."}
        withContext(NonCancellable+Dispatchers.IO){
            WorkspaceSafety.withPathLocks(storage,listOf(edit.path)){
                ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(edit.path))
                val checkpoint=records.read("checkpoint")
                check(checkpoint["@turn"]==receipt.checkpointId&&checkpoint["@paths"]==edit.path&&checkpoint[edit.path]==edit.after){"This rename's undo checkpoint is no longer current."}
                check(projectText(storage,edit.path)==edit.before){"Saved source has changed since rename. Review later edits before undoing."}
                applyRevisions(storage,records,listOf(edit))
            }
        }
        refresh(mapOf(edit.path to ActivityKind.EDITED))
    }
    event("Undid reviewed local rename in "+edit.path)
    inspect()
}
