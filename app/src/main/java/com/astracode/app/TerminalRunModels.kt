package com.astracode.app

import android.content.Context
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.buildengine.BuildDiagnosticParser
import com.astracode.terminal.TerminalCommandResult
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal data class TerminalRunStep(
    val label:String,val executable:String,val arguments:List<String>,val directory:String="",val timeoutSeconds:Int=120
)
internal data class TerminalRunConfig(
    val id:String,val name:String,val connected:Boolean,val steps:List<TerminalRunStep>,val origin:TerminalTaskOrigin?=null
)
internal enum class TerminalRunPhase { PENDING,RUNNING,SUCCEEDED,FAILED,TIMED_OUT,CANCELLED,SKIPPED,INTERRUPTED }
internal data class TerminalRunStepReceipt(
    val label:String,val phase:TerminalRunPhase=TerminalRunPhase.PENDING,val exit:Int?=null,
    val millis:Long=0,val truncated:Boolean=false
)
internal data class TerminalRunReceipt(
    val id:String,val configId:String,val configName:String,val startedMillis:Long,val elapsedMillis:Long,
    val phase:TerminalRunPhase,val steps:List<TerminalRunStepReceipt>
)
internal data class TerminalRunReadiness(val index:Int,val label:String,val executableReady:Boolean,val directoryReady:Boolean){
    val ready get()=executableReady&&directoryReady
}
internal data class TerminalRunStepOutput(val index:Int,val text:String,val links:List<TerminalFileLink>,val truncated:Boolean)
internal data class TerminalRunProgress(
    val receipt:TerminalRunReceipt,val outputs:List<TerminalRunStepOutput> = emptyList(),
    val liveIndex:Int?=null,val liveStdout:String="",val detail:String=""
)

/** The hosting workspace owns the cross-screen busy/dirty gate. No task can run without
 * explicit acquisition of that gate; there is no implicit background launch or auto replay. */
internal data class TerminalProjectTaskGate(
    val tryBegin:()->Boolean,val finish:suspend ()->Unit,val openSource:((String,Int)->Unit)?=null
)

private fun terminalRunId(id:String)=id.also{
    require(it.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))){"Invalid run identifier"}
}
internal fun newTerminalRunId():String=UUID.randomUUID().toString()
private fun terminalRunName(name:String)=name.also{
    require(it.matches(Regex("[A-Za-z0-9 _.-]{1,48}"))&&it==it.trim()&&!terminalRetentionSensitive("",it)){"Use a short non-secret name"}
}

private fun terminalRunFolderName(relative:String){
    require(relative.length<=300&&relative==relative.trim()&&relative.none(Char::isISOControl)&&'\\' !in relative)
    require(relative.isEmpty()||relative.split('/').all{it.isNotEmpty()&&it!="."&&it!=".."&&it!=".git"&&!it.startsWith(".astracode-")})
    require(!terminalRetentionSensitive("cd "+relative,"")){"Do not store likely credential paths"}
}
private val terminalNetworkTools=setOf("curl","wget","ssh","scp","sftp","rsync","telnet","nc","ncat","npx","gh")
private val terminalPackageTools=setOf("npm","pnpm","yarn","pip","pip3","pkg","apt","apt-get","cargo","gem","go")
private val wrapperInvocation=Regex("""(?:^|[\s/'"&;|()])gradlew(?:$|[\s'"&;|()])""")
private val shellPrograms=setOf("sh","bash","dash","zsh","fish","ksh")
private val connectedActions=setOf("add","install","ci","update","upgrade","publish","download","fetch","pull","push","clone","ls-remote","submodule")
private val packageRegistryActions=setOf("exec","x","dlx","view","info","search","outdated","audit","pack","wheel")
private val terminalRemoteUrl=Regex("""(?i)(?:https?|ssh|ftp|git)://|(?:^|[\s=@])(?:github:|gitlab:|bitbucket:|git\+)|(?:^|[\s=])[^/\s:@]+@[^/\s:@]+:[^\s]+""")
private val npmRemoteShorthand=Regex("""[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:#[^\s]*)?""")

/** Only the exact, non-negated, unambiguous option for that executable counts.
 * A flag belonging to another package manager, or an option after "--", does
 * not establish offline intent. Fail closed on repeated/assigned/negated flags. */
private fun terminalHasOfflineFlag(arguments:List<String>,flag:String):Boolean{
    val options=arguments.takeWhile{it!="--"}
    val matching=options.filter{
        val name=it.substringBefore('=').lowercase()
        val opposite=if(flag.startsWith("--no-"))"--"+flag.removePrefix("--no-")
            else "--no-"+flag.removePrefix("--")
        // npm accepts abbreviated options, including --off=false and
        // --no-of. Reject any possibly ambiguous prefix rather than
        // allowing a later option to silently restore network access.
        name.length>2&&name.startsWith("--")&&(flag.startsWith(name)||opposite.startsWith(name))
    }
    if(matching!=listOf(flag))return false
    val index=options.indexOf(flag)
    // Boolean options in some CLIs consume a separate true/false value.
    val next=options.getOrNull(index+1)?.lowercase()?:return true
    return next !in setOf("false","0","no","off","true","1","yes","on")
}
/** Conservative classification of direct network-intent commands. Local project scripts
 * can still access network if written to do so: this is not an OS sandbox. */
internal fun terminalStepNeedsNetwork(step:TerminalRunStep):Boolean{
    val tool=step.executable.lowercase()
    val args=step.arguments.map{it.lowercase()}
    if(tool in terminalNetworkTools)return true
    if(args.any{terminalRemoteUrl.containsMatchIn(it)})return true
    if(tool=="git"&&args.any{it in connectedActions})return true
    val pip=tool.matches(Regex("pip(?:[23](?:[.][0-9]+)?)?"))||
        tool.startsWith("python")&&args.zipWithNext().any{(option,module)->option=="-m"&&module=="pip"}
    val packageTool=tool in terminalPackageTools||pip
    // Newly resolved native commands use the same explicit connection policy.
    // Include common package-manager aliases and default install actions, not just
    // the literal "install" verb (npm i, pkg reinstall, yarn with no command).
    val aptAction=tool in setOf("pkg","apt","apt-get")&&args.any{it in setOf("reinstall","dist-upgrade","full-upgrade","source","build-dep","satisfy")}
    val npmAlias=tool=="npm"&&"i" in args
    val yarnDefault=tool=="yarn"&&args.all{it.startsWith('-')}&&args.none{it in setOf("--help","-h","--version","-v")}
    if(packageTool&&(args.any{it in connectedActions||it in packageRegistryActions}||aptAction||npmAlias||yarnDefault)){
        // npm's --offline and pip's --no-index are not interchangeable.
        // Other managers must use their reviewed connected profile until a
        // corresponding verified local-only operation is implemented.
        val offline=when{
            tool=="npm"->terminalHasOfflineFlag(step.arguments,"--offline")&&
                args.none{npmRemoteShorthand.matches(it)}&&
                args.none{it in setOf("exec","x","dlx","view","info","search","outdated","audit","publish")}
            pip->terminalHasOfflineFlag(step.arguments,"--no-index")&&
                args.none{it in setOf("publish","search","outdated")}
            else->false
        }
        if(!offline)return true
    }
    // A wrapper can download its distribution before Gradle receives --offline.
    // Installed Gradle itself may use a prepared local distribution/cache.
    if(tool=="gradlew"||tool in shellPrograms&&args.any{wrapperInvocation.containsMatchIn(it)})return true
    if(tool=="go"&&("get" in args||"mod" in args&&args.any{it in setOf("tidy","download","vendor","graph","why","verify")}))return true
    return tool=="gradle"&&!terminalHasOfflineFlag(step.arguments,"--offline")
}
internal fun terminalRunCommand(step:TerminalRunStep):String{
    require(step.executable.matches(Regex("[A-Za-z][A-Za-z0-9_.+-]{0,63}"))&&
        step.executable.lowercase() !in setOf("su","sudo","doas","run-as","sshpass","env","printenv","history")){"Enter a supported local program name, not shell syntax or a privilege escalation tool"}
    require(step.arguments.size<=24&&step.arguments.all{it.length<=512&&it.none(Char::isISOControl)}){"At most 24 literal arguments of 512 characters"}
    val raw=(listOf(step.executable)+step.arguments).joinToString(" ")
    require(!terminalRetentionSensitive(raw,step.arguments.joinToString("\n"))){"Do not save credentials, tokens or potentially sensitive command arguments"}
    val command=(listOf(step.executable)+step.arguments).joinToString(" ",transform=::terminalShellQuote)
    require(command.length<=6000){"The command exceeds the reviewed argv limit"}
    return command
}
internal fun validateTerminalRunConfig(config:TerminalRunConfig,enforceConnection:Boolean=true){
    terminalRunId(config.id);terminalRunName(config.name)
    config.origin?.let(::validateTerminalTaskOrigin)
    require(config.steps.size in 1..6){"Choose one to six sequential steps"}
    require(config.steps.sumOf{it.timeoutSeconds.toLong()}<=1800){"Combined task timeout must not exceed 30 minutes"}
    var total=0
    config.steps.forEach{step->
        terminalRunName(step.label);terminalRunFolderName(step.directory)
        require(step.timeoutSeconds in 5..900){"Each step timeout must be 5–900 seconds"}
        total+=terminalRunCommand(step).length
        require(!enforceConnection||config.connected||!terminalStepNeedsNetwork(step)){"Recognized connected command. Enable the connected profile explicitly, or choose an offline-compatible command."}
    }
    require(total<=16000){"Combined command arguments exceed the profile limit"}
}
internal fun terminalRunPreflight(config:TerminalRunConfig,root:File,available:(String)->Boolean):List<TerminalRunReadiness>{
    validateTerminalRunConfig(config)
    verifyTerminalTaskOrigin(config,root)
    return config.steps.mapIndexed{index,step->
        val folder=runCatching{terminalLocalDirectory(root,step.directory)}.isSuccess
        val executable=runCatching{available(step.executable)}.getOrDefault(false)
        TerminalRunReadiness(index,step.label,executable,folder)
    }
}

internal fun encodeTerminalRunConfigs(configs:List<TerminalRunConfig>):String{
    require(configs.size<=20&&configs.map{it.id}.distinct().size==configs.size&&
        configs.map{it.name.lowercase()}.distinct().size==configs.size)
    val rows=JSONArray()
    configs.forEach{config->
        // Preserve legacy local profiles made before new connected-command recognition.
        // They remain readable/editable but cannot pass current save/readiness/run validation.
        validateTerminalRunConfig(config,enforceConnection=false)
        val steps=JSONArray()
        config.steps.forEach{step->
            val argv=JSONArray()
            step.arguments.forEach{argv.put(it)}
            steps.put(JSONObject().put("label",step.label).put("program",step.executable).put("argv",argv)
                .put("cwd",step.directory).put("seconds",step.timeoutSeconds))
        }
        val row=JSONObject().put("id",config.id).put("name",config.name).put("connected",config.connected).put("steps",steps)
        config.origin?.let{row.put("origin",JSONObject().put("path",it.path).put("sha256",it.sha256))}
        rows.put(row)
    }
    return JSONObject().put("schema",1).put("configs",rows).toString().also{require(it.length<=350_000)}
}
internal fun decodeTerminalRunConfigs(raw:String):List<TerminalRunConfig>{
    require(raw.length in 1..350_000)
    val root=JSONObject(raw);require(root.getInt("schema")==1)
    val rows=root.getJSONArray("configs");require(rows.length()<=20)
    val result=(0 until rows.length()).map{i->
        val row=rows.getJSONObject(i);val steps=row.getJSONArray("steps");require(steps.length() in 1..6)
        TerminalRunConfig(row.getString("id"),row.getString("name"),row.getBoolean("connected"),(0 until steps.length()).map{j->
            val step=steps.getJSONObject(j);val argv=step.getJSONArray("argv");require(argv.length()<=24)
            TerminalRunStep(step.getString("label"),step.getString("program"),(0 until argv.length()).map{argv.getString(it)},
                step.getString("cwd"),step.getInt("seconds"))
        },if(row.has("origin"))row.getJSONObject("origin").let{TerminalTaskOrigin(it.getString("path"),it.getString("sha256"))} else null)
    }
    // Revalidate all values and uniqueness on import, without executing or resolving any tool.
    encodeTerminalRunConfigs(result)
    return result
}
private fun validateRunReceipt(receipt:TerminalRunReceipt){
    terminalRunId(receipt.id);terminalRunId(receipt.configId);terminalRunName(receipt.configName)
    require(receipt.steps.size in 1..6&&receipt.startedMillis>=0&&receipt.elapsedMillis in 0..86_400_000L)
    require(receipt.phase in setOf(TerminalRunPhase.RUNNING,TerminalRunPhase.SUCCEEDED,TerminalRunPhase.FAILED,TerminalRunPhase.TIMED_OUT,
        TerminalRunPhase.CANCELLED,TerminalRunPhase.INTERRUPTED))
    receipt.steps.forEach{step->
        terminalRunName(step.label);require(step.millis in 0..86_400_000L&&step.exit?.let{it in 0..255}!=false)
        if(step.phase==TerminalRunPhase.SUCCEEDED)require(step.exit==0)
        if(step.phase in setOf(TerminalRunPhase.PENDING,TerminalRunPhase.RUNNING,TerminalRunPhase.CANCELLED,TerminalRunPhase.SKIPPED,TerminalRunPhase.INTERRUPTED,TerminalRunPhase.TIMED_OUT))
            require(step.exit==null)
    }
    if(receipt.phase==TerminalRunPhase.SUCCEEDED)require(receipt.steps.all{it.phase==TerminalRunPhase.SUCCEEDED})
    if(receipt.phase!=TerminalRunPhase.RUNNING)require(receipt.steps.none{it.phase==TerminalRunPhase.RUNNING||it.phase==TerminalRunPhase.PENDING})
}
internal fun encodeTerminalRunReceipts(receipts:List<TerminalRunReceipt>):String{
    require(receipts.size<=50&&receipts.map{it.id}.distinct().size==receipts.size)
    val rows=JSONArray()
    receipts.forEach{receipt->
        validateRunReceipt(receipt)
        val steps=JSONArray()
        receipt.steps.forEach{step->
            steps.put(JSONObject().put("label",step.label).put("phase",step.phase.name).put("exit",step.exit?:JSONObject.NULL)
                .put("millis",step.millis).put("truncated",step.truncated))
        }
        rows.put(JSONObject().put("id",receipt.id).put("config",receipt.configId).put("name",receipt.configName)
            .put("started",receipt.startedMillis).put("elapsed",receipt.elapsedMillis).put("phase",receipt.phase.name).put("steps",steps))
    }
    return JSONObject().put("schema",1).put("metadataOnly",true).put("runs",rows).toString().also{require(it.length<=200_000)}
}
internal fun decodeTerminalRunReceipts(raw:String):List<TerminalRunReceipt>{
    require(raw.length in 1..200_000)
    val root=JSONObject(raw);require(root.getInt("schema")==1&&root.getBoolean("metadataOnly"))
    val rows=root.getJSONArray("runs");require(rows.length()<=50)
    val result=(0 until rows.length()).map{i->
        val row=rows.getJSONObject(i);val steps=row.getJSONArray("steps");require(steps.length() in 1..6)
        TerminalRunReceipt(row.getString("id"),row.getString("config"),row.getString("name"),row.getLong("started"),row.getLong("elapsed"),
            TerminalRunPhase.valueOf(row.getString("phase")),(0 until steps.length()).map{j->
                val step=steps.getJSONObject(j)
                TerminalRunStepReceipt(step.getString("label"),TerminalRunPhase.valueOf(step.getString("phase")),if(step.isNull("exit"))null else step.getInt("exit"),
                    step.getLong("millis"),step.getBoolean("truncated"))
            })
    }
    encodeTerminalRunReceipts(result)
    return result
}
internal fun terminalInterruptedReceipt(receipt:TerminalRunReceipt):TerminalRunReceipt{
    if(receipt.phase!=TerminalRunPhase.RUNNING)return receipt
    return receipt.copy(phase=TerminalRunPhase.INTERRUPTED,steps=receipt.steps.map{step->
        when(step.phase){
            TerminalRunPhase.RUNNING->step.copy(phase=TerminalRunPhase.INTERRUPTED,exit=null)
            TerminalRunPhase.PENDING->step.copy(phase=TerminalRunPhase.SKIPPED)
            else->step
        }
    })
}

/** A process-local guard protects against two independently opened run panels; the host
 * additionally owns the broader project/agent/build/terminal permission and busy gate. */
private object TerminalRunRegistry{
    private val active=mutableMapOf<String,String>()
    @Synchronized fun acquire(key:String,id:String){
        require(active[key]==null){"A reviewed run is already active for this workspace"}
        active[key]=id
    }
    @Synchronized fun release(key:String,id:String){if(active[key]==id)active.remove(key)}
    @Synchronized fun running(key:String,id:String)=active[key]==id
    @Synchronized fun running(key:String)=active.containsKey(key)
}
private fun terminalRunWorkspaceKey(root:File):String=MessageDigest.getInstance("SHA-256").digest(root.canonicalPath.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}

internal class TerminalRunStore(context:Context,private val root:File){
    private val key=terminalRunWorkspaceKey(root)
    private val preferences=context.applicationContext.getSharedPreferences("terminal_run_configs_v1",Context.MODE_PRIVATE)
    private fun get(field:String)=preferences.getString(key+"."+field,null)
    private fun set(field:String,value:String){
        check(preferences.edit().putString(key+"."+field,value).commit()){"Could not save local run records"}
    }
    fun configs():List<TerminalRunConfig> = synchronized(lock){get("configs")?.let(::decodeTerminalRunConfigs).orEmpty()}
    fun upsert(config:TerminalRunConfig,expected:TerminalRunConfig?){
        synchronized(lock){
            validateTerminalRunConfig(config)
            verifyTerminalTaskOrigin(config,root)
            val current=configs()
            require(current.firstOrNull{it.id==config.id}==expected){"Configuration changed. Reopen it before saving."}
            set("configs",encodeTerminalRunConfigs(current.filterNot{it.id==config.id}+config))
        }
    }
    fun remove(config:TerminalRunConfig){
        synchronized(lock){
            val current=configs()
            require(current.firstOrNull{it.id==config.id}==config){"Configuration changed. Review again."}
            set("configs",encodeTerminalRunConfigs(current.filterNot{it.id==config.id}))
        }
    }
    fun historyEnabled()=preferences.getBoolean(key+".history",true)
    fun setHistoryEnabled(enabled:Boolean){
        synchronized(lock){
            require(!TerminalRunRegistry.running(key)){"Finish the current run before changing receipt retention"}
            check(preferences.edit().putBoolean(key+".history",enabled).commit())
        }
    }
    fun receipts():List<TerminalRunReceipt> = synchronized(lock){
        val previous=get("receipts")?.let(::decodeTerminalRunReceipts).orEmpty()
        val restored=previous.map{if(it.phase==TerminalRunPhase.RUNNING&&!TerminalRunRegistry.running(key,it.id))terminalInterruptedReceipt(it)else it}
        if(restored!=previous)set("receipts",encodeTerminalRunReceipts(restored))
        restored
    }
    fun record(receipt:TerminalRunReceipt){
        synchronized(lock){
            if(!historyEnabled())return
            val previous=get("receipts")?.let(::decodeTerminalRunReceipts).orEmpty()
            set("receipts",encodeTerminalRunReceipts((previous.filterNot{it.id==receipt.id}+receipt).takeLast(50)))
        }
    }
    fun clearHistory(){
        synchronized(lock){
            require(!TerminalRunRegistry.running(key)&&receipts().none{it.phase==TerminalRunPhase.RUNNING}){"Wait until the current run finishes"}
            set("receipts",encodeTerminalRunReceipts(emptyList()))
        }
    }
    private companion object { val lock=Any() }
}

/** Existing bounded source diagnostic parser plus the terminal's plain path links. Only
 * currently existing regular workspace text files become clickable, never signing paths. */
internal fun terminalRunSourceLinks(root:File,cwd:File,output:String,workingRelative:String):List<TerminalFileLink>{
    val base=root.canonicalFile
    val directory=cwd.canonicalFile
    val parser=BuildDiagnosticParser()
    fun diagnostics(at:File,prefix:String)=parser.parse(output,at).take(30).map{
        TerminalFileLink(if(prefix.isBlank())it.path else prefix+"/"+it.path,it.line)
    }
    val candidates=safeTerminalLinks(output,workingRelative)+diagnostics(directory,workingRelative)+
        (if(directory==base)emptyList()else diagnostics(base,""))
    return candidates.distinct().filter{link->
        runCatching{
            require(link.line>0&&WorkspaceSafety.validatePath(link.path)==link.path&&isAiWorkspaceTextFile(link.path)&&!isSigningMaterial(link.path))
            val file=File(base,link.path)
            require(file.canonicalFile==file.absoluteFile&&file.isFile&&file.path.startsWith(base.path+File.separator))
            true
        }.getOrDefault(false)
    }.take(18)
}

private class TerminalRunLiveBuffer(private val emit:(String)->Unit){
    private val buffer=StringBuilder()
    private var last=0L
    private var lines=0
    private var closed=false
    @Synchronized fun line(raw:String){
        if(closed)return
        val line=if(terminalRetentionSensitive("",raw))"[Possible sensitive line withheld]" else safeTerminalDisplay(raw.terminalTextHead(4096))
        buffer.append(line).append('\n');lines++
        while(buffer.length>8192||lines>200){val end=buffer.indexOf("\n");if(end<0)break;buffer.delete(0,end+1);lines--}
        val now=System.nanoTime()
        if(last==0L||now-last>=125_000_000L){last=now;emit(buffer.toString())}
    }
    @Synchronized fun close(){closed=true}
}

/** Sequential local execution with exact argv display, actual command receipts, and a
 * write-ahead metadata journal. A failed/cancelled/timed-out step prevents later steps.
 * The provided executor owns real bounded process-group cleanup. */
internal class TerminalTaskRunner(private val root:File,
    private val available:(String)->Boolean,
    private val execute:(TerminalRunStep,String,File,(String)->Unit)->TerminalCommandResult){
    fun run(config:TerminalRunConfig,record:(TerminalRunReceipt)->Unit={},publish:(TerminalRunProgress)->Unit={}):TerminalRunProgress{
        val reviewed=terminalRunPreflight(config,root,available)
        require(reviewed.all{it.ready}){"Task readiness failed. Check installed tools and working folders."}
        val id=newTerminalRunId();val key=terminalRunWorkspaceKey(root)
        TerminalRunRegistry.acquire(key,id)
        val startedAt=System.nanoTime()
        var receipt=TerminalRunReceipt(id,config.id,config.name,System.currentTimeMillis(),0,TerminalRunPhase.RUNNING,
            config.steps.map{TerminalRunStepReceipt(it.label)})
        val outputs=mutableListOf<TerminalRunStepOutput>()
        var active:Int?=null
        var stepAt=startedAt
        
        fun elapsed(since:Long)=((System.nanoTime()-since)/1_000_000L).coerceIn(0L,86_400_000L)
        fun notify(progress:TerminalRunProgress){runCatching{publish(progress)}}
        fun update(index:Int,next:TerminalRunStepReceipt){
            receipt=receipt.copy(elapsedMillis=elapsed(startedAt),steps=receipt.steps.toMutableList().apply{set(index,next)})
            record(receipt)
            notify(TerminalRunProgress(receipt,outputs.toList()))
        }
        fun finish(phase:TerminalRunPhase,detail:String,persist:Boolean=true):TerminalRunProgress{
            receipt=receipt.copy(phase=phase,elapsedMillis=elapsed(startedAt),steps=receipt.steps.map{step->
                when(step.phase){
                    TerminalRunPhase.PENDING->step.copy(phase=TerminalRunPhase.SKIPPED)
                    TerminalRunPhase.RUNNING->step.copy(phase=if(phase==TerminalRunPhase.CANCELLED)TerminalRunPhase.CANCELLED else TerminalRunPhase.FAILED,
                        millis=elapsed(stepAt))
                    else->step
                }
            })
            if(persist)record(receipt)
            return TerminalRunProgress(receipt,outputs.toList(),detail=detail).also(::notify)
        }
        fun checkInterrupt(){if(Thread.currentThread().isInterrupted)throw InterruptedException("Terminal run cancelled")}
        try{
            record(receipt);notify(TerminalRunProgress(receipt))
            for((i,step) in config.steps.withIndex()){
                checkInterrupt()
                active=i;stepAt=System.nanoTime()
                // Recheck executable and directory just before running each previously reviewed step.
                verifyTerminalTaskOrigin(config,root)
                require(available(step.executable)){"Tool no longer available: "+step.executable}
                val cwd=terminalLocalDirectory(root,step.directory)
                val command=terminalRunCommand(step)
                update(i,TerminalRunStepReceipt(step.label,TerminalRunPhase.RUNNING))
                val running=receipt
                val earlier=outputs.toList()
                val live=TerminalRunLiveBuffer{line->notify(TerminalRunProgress(running,earlier,i,line))}
                val result=try{execute(step,command,cwd,live::line)}finally{live.close()}
                require(result.command==command&&File(result.workingDirectory).canonicalFile==cwd){"Unmatched terminal command receipt"}
                val captured=result.standardOutput+"\n"+result.standardError
                val sensitive=terminalRetentionSensitive(command,captured)
                val tail=if(sensitive)"[Possible sensitive command output withheld]" else safeTerminalDisplay(captured).terminalTextTail(16000)
                val lines=tail.lineSequence().toList()
                val display=if(lines.size>300)lines.takeLast(300).joinToString("\n")else tail
                val displayBounded=result.outputTruncated||captured.length>16000||lines.size>300
                outputs+=TerminalRunStepOutput(i,display,if(sensitive)emptyList() else terminalRunSourceLinks(root,cwd,display,step.directory),displayBounded)
                val phase=when{result.timedOut->TerminalRunPhase.TIMED_OUT;result.exitCode==0->TerminalRunPhase.SUCCEEDED;else->TerminalRunPhase.FAILED}
                update(i,TerminalRunStepReceipt(step.label,phase,if(result.timedOut)null else result.exitCode?.takeIf{it in 0..255},
                    result.durationMillis.coerceIn(0L,86_400_000L),displayBounded))
                active=null
                if(phase!=TerminalRunPhase.SUCCEEDED)return finish(phase,"Stopped at "+step.label+". Later steps were not run.")
            }
            checkInterrupt()
            return finish(TerminalRunPhase.SUCCEEDED,"All reviewed steps completed with exit 0.")
        }catch(cancel:InterruptedException){
            Thread.interrupted()
            try{runCatching{finish(TerminalRunPhase.CANCELLED,"Run cancelled; no later step started.",persist=true)}
                .onFailure{finish(TerminalRunPhase.CANCELLED,"Run cancelled; local recovery metadata could not be saved.",persist=false)}}
            finally{Thread.currentThread().interrupt()}
            throw cancel
        }catch(cancel:CancellationException){
            runCatching{finish(TerminalRunPhase.CANCELLED,"Run cancelled; no later step started.",persist=true)}
                .onFailure{finish(TerminalRunPhase.CANCELLED,"Run cancelled; local recovery metadata could not be saved.",persist=false)}
            throw cancel
        }catch(error:Exception){
            // A failure to persist the write-ahead or result journal also stops the sequence.
            val message=error.message.orEmpty()
            val otherDetail=if(terminalRetentionSensitive("",message))"Operation failed; potentially sensitive details withheld."else safeTerminalDisplay(message).terminalTextHead(300).ifBlank{"Operation failed."}
            val failedIndex=active
            if(failedIndex!=null&&receipt.steps[failedIndex].phase==TerminalRunPhase.PENDING){
                receipt=receipt.copy(steps=receipt.steps.toMutableList().apply{set(failedIndex,TerminalRunStepReceipt(config.steps[failedIndex].label,TerminalRunPhase.FAILED))})
            }
            return runCatching{finish(TerminalRunPhase.FAILED,otherDetail)}.getOrElse{
                finish(TerminalRunPhase.FAILED,"Run stopped; local recovery metadata could not be saved.",persist=false)
            }
        }finally{TerminalRunRegistry.release(key,id)}
    }
}
