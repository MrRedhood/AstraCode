package com.astracode.app

import androidx.compose.runtime.*
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.terminal.TerminalCommandResult
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal data class NamedTerminalSession(val id:Int,val label:String,val terminal:EmbeddedTerminal)
internal class TerminalWorkspaceSessions(private val primary:EmbeddedTerminal){
    var sessions by mutableStateOf(listOf(NamedTerminalSession(1,"Shell 1",primary)))
        private set
    var active by mutableIntStateOf(1)
        private set
    var secondary by mutableStateOf<Int?>(null)
        private set
    private var nextId=2
    init { primary.proStore.layout()?.let(::loadLayout) }
    private fun loadLayout(layout:TerminalLayoutDraft){
        sessions.forEach{it.terminal.close()}
        sessions=layout.sessions.map { draft ->
            val terminal=if(draft.id==1)primary else primary.newSibling()
            terminal.restoreStartDirectory(draft.relative)
            NamedTerminalSession(draft.id,draft.name,terminal)
        }
        active=layout.active;secondary=layout.secondary
        nextId=(sessions.maxOf{it.id}+1).coerceAtMost(999990)
    }
    fun savedLayout():TerminalLayoutDraft?=primary.proStore.layout()
    fun saveReviewedLayout(drafts:List<TerminalSessionDraft>){
        require(drafts.map{it.id}==sessions.map{it.id}&&drafts.map{it.name}==sessions.map{it.label}){"Session names changed. Review again."}
        primary.proStore.saveLayout(TerminalLayoutDraft(drafts,active,secondary))
    }
    fun forgetLayout()=primary.proStore.clearLayout()
    fun restoreSavedLayout(){
        require(sessions.none{it.terminal.session?.isRunning==true}){"End active shells before restoring a saved layout."}
        loadLayout(requireNotNull(savedLayout()){"No saved layout"})
    }
    fun select(id:Int){
        require(sessions.any{it.id==id})
        if(secondary==id)secondary=active
        active=id
        if(active==secondary)secondary=null
    }
    fun create():Int{
        require(sessions.size<4){"At most four local PTYs"}
        var id=nextId++
        while(sessions.any{it.label=="Shell "+id})id=nextId++
        sessions=sessions+NamedTerminalSession(id,"Shell "+id,primary.newSibling())
        if(secondary==id)secondary=null
        active=id
        return id
    }
    fun rename(id:Int,label:String){
        val name=label.trim()
        require(name.matches(Regex("[A-Za-z0-9 _.-]{1,32}"))&&sessions.none{it.id!=id&&it.label==name}){"Choose a unique short name"}
        sessions=sessions.map{if(it.id==id)it.copy(label=name)else it}
    }
    fun split(id:Int?){
        require(id==null||id!=active&&sessions.any{it.id==id})
        secondary=id
    }
    fun remove(id:Int){
        val target=sessions.singleOrNull{it.id==id}?:return
        if(target.terminal===primary&&sessions.size==1){primary.close();return}
        require(target.terminal!==primary){"End the primary shell with its End session button"}
        target.terminal.close()
        sessions=sessions.filterNot{it.id==id}
        if(secondary==id)secondary=null
        if(active==id){active=sessions.first().id;if(secondary==active)secondary=null}
    }
    fun closeAll(){
        sessions.forEach{it.terminal.close()}
        sessions=listOf(NamedTerminalSession(1,"Shell 1",primary))
        active=1;secondary=null
    }
}
internal data class LocalCommandBlock(
    val command:String,val output:String,val exit:Int?,val millis:Long,val timedOut:Boolean,val truncated:Boolean,val recorded:Boolean,val relativeDirectory:String
){
    init{require(command.length in 1..8192&&output.length<=20000&&millis>=0L&&exit?.let{it in 0..255}!=false)}
    val summary get()=if(timedOut)"Timed out" else if(exit==null)"No exit status" else "Exit "+exit
}
private fun terminalPlainText(raw:String):String=buildString {
    // Strip control sequences *before* secret detection so colored tokens cannot evade a match.
    var at=0
    while(at<raw.length){
        val ch=raw[at++]
        val kind=if(ch=='\u001b')raw.getOrNull(at++) else when(ch){'\u009b'->'[';'\u009d'->']';'\u0090'->'P';else->null}
        if(ch=='\u001b'||(ch=='\u009b'||ch=='\u009d'||ch=='\u0090')){
            when(kind){
                '['->{while(at<raw.length){val b=raw[at++];if(b in '@'..'~')break}}
                ']','P','^','_','X'->{while(at<raw.length){val b=raw[at++];if(b=='\u0007'||b=='\u009c')break;if(b=='\u001b'&&raw.getOrNull(at)=='\\'){at++;break}}}
                else->Unit
            }
            continue
        }
        if(ch=='\n'||ch=='\t'||(!ch.isISOControl()&&ch !in '\u202a'..'\u202e'&&ch !in '\u2066'..'\u2069'))append(ch)
    }
}
private val terminalCredentialAssignment=Regex("""(?i)(?:password|passwd|api[_ -]?key|access[_ -]?token|private[_ -]?key|client[_ -]?secret|authorization|cookie|session[_ -]?id)\s*[:=]\s*\S+""")
private val terminalSensitiveCommand=Regex("""(?i)(?:^|[ \t;/])(?:printenv|env|export|history|sshpass|credential)(?:$|[ \t;/])|(?:--password|--token|--secret|--api-key)(?:[ =]|$)|(?:^|[/ \t])(?:\.env(?:\.[\w-]+)?|id_rsa|id_ed25519|[^/\s]+\.(?:pem|p12|jks|key))(?:$|[/ \t])""")
internal fun terminalRetentionSensitive(command:String,output:String):Boolean{
    val a=terminalPlainText(command);val b=terminalPlainText(output)
    return a!=cleaned(a)||b!=cleaned(b)||terminalCredentialAssignment.containsMatchIn(a)||terminalCredentialAssignment.containsMatchIn(b)||
        terminalSensitiveCommand.containsMatchIn(a)||b.contains("-----BEGIN",true)
}
internal fun safeTerminalDisplay(text:String):String=cleaned(terminalPlainText(text))
internal fun localCommandBlock(result:TerminalCommandResult,recorded:Boolean,workspaceRoot:File):LocalCommandBlock{
    val base=workspaceRoot.canonicalFile
    val cwd=File(result.workingDirectory).canonicalFile
    val relative=if(cwd==base||cwd.path.startsWith(base.path+File.separator))cwd.relativeTo(base).invariantSeparatorsPath else ".."
    val raw=result.standardOutput+"\n"+result.standardError
    val sensitive=terminalRetentionSensitive(result.command,raw)
    return LocalCommandBlock(
        if(sensitive)"[Sensitive command withheld]" else safeTerminalDisplay(result.command).terminalTextHead(8192).ifBlank{"Shell command"},
        if(sensitive)"[Possible sensitive content not retained in command blocks. View existing local Quick Run output if needed.]" else safeTerminalDisplay(raw).terminalTextHead(20000),
        result.exitCode?.takeIf{it in 0..255},result.durationMillis.coerceAtLeast(0),result.timedOut,
        result.outputTruncated||raw.length>20000,recorded&&!sensitive,relative)
}
internal class TerminalRecordBook{
    var recording by mutableStateOf(false)
    var blocks by mutableStateOf(emptyList<LocalCommandBlock>())
        private set
    fun add(block:LocalCommandBlock){blocks=(blocks+block).takeLast(40)}
    fun clear(){blocks=emptyList()}
    fun export():String{
        val selected=blocks.filter{it.recorded && !terminalRetentionSensitive(it.command,it.output)}
        require(selected.isNotEmpty()){"No recorded commands"}
        val rows=JSONArray()
        selected.forEach{b->
            // Export output only: no executable command text, no command working directory.
            rows.put(JSONObject().put("output",safeTerminalDisplay(b.output)).put("exit",b.exit?:JSONObject.NULL)
                .put("millis",b.millis).put("timeout",b.timedOut).put("truncated",b.truncated))
        }
        return JSONObject().put("schema",1).put("outputOnly",true).put("blocks",rows).toString().also{require(it.length<=1_048_576)}
    }
}
internal data class TerminalOutputReplay(val output:String,val exit:Int?,val millis:Long,val timedOut:Boolean,val truncated:Boolean)
internal fun decodeTerminalOutputReplay(text:String):List<TerminalOutputReplay>{
    require(text.length in 1..1_048_576)
    val root=ContractJson(text,1_048_576).parse() as? Map<*,*>?:error("Expected recording")
    require(root.keys==setOf("schema","outputOnly","blocks")&&(root["schema"] as? java.math.BigDecimal)?.intValueExact()==1&&root["outputOnly"]==true)
    val rows=root["blocks"] as? List<*>?:error("Invalid recording blocks")
    require(rows.size in 1..40)
    return rows.map{item->
        val obj=item as? Map<*,*>?:error("Invalid block")
        require(obj.keys==setOf("output","exit","millis","timeout","truncated"))
        val raw=obj["output"] as? String?:error("Invalid output")
        require(raw.length<=20000)
        val exit=obj["exit"]?.let{(it as? java.math.BigDecimal)?.intValueExact()?.also{n->require(n in 0..255)}?:error("Invalid exit")}
        val millis=(obj["millis"] as? java.math.BigDecimal)?.longValueExact()?.also{require(it in 0..86400000)}?:error("Invalid duration")
        val timedOut=obj["timeout"] as? Boolean?:error("Invalid timeout state")
        val truncated=obj["truncated"] as? Boolean?:error("Invalid truncated state")
        val display=if(terminalRetentionSensitive("",raw))"[Possible sensitive output withheld from replay]" else  safeTerminalDisplay(raw)
        TerminalOutputReplay(display,exit,millis,timedOut,truncated)
    }
}
internal data class TerminalFileLink(val path:String,val line:Int)
internal fun safeTerminalLinks(output:String,workingRelative:String=""):List<TerminalFileLink>{
    val regex=Regex("""(?:^|[\s("'=])([A-Za-z0-9_./+-]{1,180}\.(?:kt|kts|java|xml|js|jsx|ts|tsx|py|c|cpp|h|hpp|rs|go|dart|smali)):(\d{1,7})(?::\d{1,7})?""",RegexOption.MULTILINE)
    return regex.findAll(output.take(20000)).mapNotNull{match->
        val path=match.groupValues[1]
        val line=match.groupValues[2].toIntOrNull()?.takeIf{it>0}?:return@mapNotNull null
        if(path.startsWith('/')||path.split('/').any{it==".."||it=="."||it.isBlank()})return@mapNotNull null
        val relative=if(workingRelative.isBlank())path else "$workingRelative/$path"
        val normalized=runCatching{WorkspaceSafety.validatePath(relative)}.getOrNull()?:return@mapNotNull null
        if(normalized!=relative||!isAiWorkspaceTextFile(relative)||isSigningMaterial(relative))return@mapNotNull null
        TerminalFileLink(relative,line)
    }.distinct().take(18).toList()
}
private val terminalCommandCompletions=listOf("pwd","ls","ls -la","git status","git diff","git log","./gradlew tasks","./gradlew --offline test","npm test","npm run build","node --test","python -m pytest","find","grep","cat","cd","mkdir","printf")
internal fun localTerminalCompletions(input:String,candidates:List<String>):List<String>{
    if(input.length>220||input.any{it in "\n\r;&|<>\u0060$\\\"'"})return emptyList()
    val exact=terminalCommandCompletions.filter{it.startsWith(input,true)&&it!=input}
    val command=Regex("""(cd|cat|ls|head|tail)\s+([A-Za-z0-9_.+-]*)""").matchEntire(input)
    val files=if(command!=null)candidates.filter{it.matches(Regex("[A-Za-z0-9_.+-]{1,120}"))&&!it.startsWith('.')&&
        it.startsWith(command.groupValues[2],true)&&it!=command.groupValues[2]}.map{command.groupValues[1]+" "+it}else emptyList()
    return (exact+files).distinct().take(8)
}
internal fun terminalCompletionNames(root:File,directory:String):List<String>{
    val base=root.canonicalFile
    val folder=File(directory).canonicalFile
    if(!folder.isDirectory||(folder!=base&&!folder.path.startsWith(base.path+File.separator)))return emptyList()
    return folder.listFiles().orEmpty().asSequence().take(250).filter{
        it.name.matches(Regex("[A-Za-z0-9_.+-]{1,120}"))&&it.canonicalFile==it.absoluteFile&&
            !it.name.startsWith('.')&&!isSigningMaterial(it.name)&&!it.name.contains("secret",true)&&!it.name.contains("credential",true)
    }.map{it.name}.sorted().toList()
}
