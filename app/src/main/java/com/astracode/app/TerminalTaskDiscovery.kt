package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import org.json.JSONObject

/** Candidate names, invocations and exact source fingerprints only. Manifest bodies are
 * not retained or displayed: package scripts may contain credentials or arbitrary code. */
internal data class TerminalTaskOrigin(val path:String,val sha256:String)
internal data class TerminalDiscoveredTask(val name:String,val description:String,val step:TerminalRunStep,val origin:TerminalTaskOrigin)
internal data class TerminalTaskDiscoveryReport(val tasks:List<TerminalDiscoveredTask>,val notes:List<String>)
private val taskManifests=listOf("package.json","Makefile","makefile","GNUmakefile","build.gradle","build.gradle.kts")
private val taskNamePattern=Regex("[A-Za-z][A-Za-z0-9_:-]{0,38}")
private val makeTargetPattern=Regex("[A-Za-z][A-Za-z0-9_.-]{0,38}")
private const val TASK_MANIFEST_LIMIT=256*1024
private const val TASK_COUNT_LIMIT=60

internal fun validateTerminalTaskOrigin(origin:TerminalTaskOrigin){
    require(origin.path.length in 1..320&&WorkspaceSafety.validatePath(origin.path)==origin.path&&
        origin.path.substringAfterLast('/') in taskManifests&&
        origin.path.split('/').none{it.startsWith('.')||isSigningMaterial(it)}&&
        !terminalRetentionSensitive("cd "+origin.path,"")){"Invalid task manifest source"}
    require(origin.sha256.matches(Regex("[a-f0-9]{64}"))){"Invalid task source fingerprint"}
}

private data class TaskManifest(val text:String,val digest:String)
private fun readTaskManifest(root:File,relative:String):TaskManifest{
    val base=root.canonicalFile
    val path=File(base,relative)
    require(path.absoluteFile==path.canonicalFile&&path.path.startsWith(base.path+File.separator)){"Unsafe manifest path"}
    val file=path.toPath()
    val before=Files.readAttributes(file,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
    require(before.isRegularFile&&before.size() in 1..TASK_MANIFEST_LIMIT.toLong()){"Manifest is not a bounded regular file"}
    val bytes=ByteArray(before.size().toInt())
    Files.newByteChannel(file,setOf(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)).use{channel->
        val buffer=ByteBuffer.wrap(bytes)
        while(buffer.hasRemaining()){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            require(channel.read(buffer)>0){"Manifest changed during read"}
        }
        require(channel.read(ByteBuffer.allocate(1))==-1){"Manifest changed during read"}
    }
    val after=Files.readAttributes(file,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS)
    require(after.isRegularFile&&before.size()==after.size()&&before.lastModifiedTime()==after.lastModifiedTime()&&
        before.fileKey()==after.fileKey()&&path.absoluteFile==path.canonicalFile){"Manifest changed during read"}
    val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    val digest=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    return TaskManifest(text,digest)
}

/** Inspect only explicitly selected workspace directory, never traverse dependencies or
 * load build scripts. Every result is a static candidate, not a claim a task is runnable. */
internal fun discoverTerminalProjectTasks(root:File,directory:String=""):TerminalTaskDiscoveryReport{
    val folder=terminalLocalDirectory(root,directory)
    require(directory.isBlank()||directory.split('/').none{it.startsWith('.')||isSigningMaterial(it)||
        it in setOf("node_modules","build","dist","vendor")}){"Choose an ordinary source directory"}
    require(!terminalRetentionSensitive("cd "+directory,"")){"Choose a nonsecret source directory"}
    val notes=mutableListOf<String>()
    val tasks=mutableListOf<TerminalDiscoveredTask>()
    val existing=taskManifests.filter{Files.exists(File(folder,it).toPath(),LinkOption.NOFOLLOW_LINKS)}
    val gradleFiles=existing.filter{it.startsWith("build.gradle")}
    if(gradleFiles.size>1)notes+="Multiple Gradle build files; automatic candidates omitted."
    for(name in existing){
        if(Thread.currentThread().isInterrupted)throw InterruptedException()
        if(name in gradleFiles&&gradleFiles.size>1)continue
        val relative=if(directory.isEmpty())name else "$directory/$name"
        try{
            val manifest=readTaskManifest(root,relative)
            val origin=TerminalTaskOrigin(relative,manifest.digest)
            validateTerminalTaskOrigin(origin)
            fun add(label:String,display:String,program:String,args:List<String>){
                if(tasks.size>=TASK_COUNT_LIMIT)return
                val step=TerminalRunStep(display.replace(':','_'),program,args,directory,300)
                val config=TerminalRunConfig(newTerminalRunId(),step.label,terminalStepNeedsNetwork(step),listOf(step),origin)
                if(runCatching{validateTerminalRunConfig(config)}.isSuccess&&tasks.none{it.origin==origin&&it.step==step})
                    tasks+=TerminalDiscoveredTask(label,display,step,origin)
            }
            when(name){
                "package.json"->{
                    val scripts=JSONObject(manifest.text).optJSONObject("scripts")
                    if(scripts!=null){
                        val keys=scripts.keys().asSequence().filter{taskNamePattern.matches(it)&&scripts.opt(it) is String}
                            .sorted().take(TASK_COUNT_LIMIT)
                        keys.forEach{key->add(key,"npm "+key,"npm",listOf("--offline","run",key))}
                    }
                }
                "Makefile","makefile","GNUmakefile"->{
                    // Single simple explicit targets only. Ignore assignments, special,
                    // pattern, multi-target rules and generated targets.
                    val pattern=Regex("^([A-Za-z][A-Za-z0-9_.-]{0,38}):(?:[ \t]|$)")
                    manifest.text.lineSequence().filter{it.length<=2048}.mapNotNull{pattern.find(it)?.groupValues?.get(1)}
                        .distinct().take(TASK_COUNT_LIMIT).forEach{target->
                            if(makeTargetPattern.matches(target))add(target,"Make "+target,"make",listOf("-f",name,"--",target))
                        }
                }
                else->{
                    // Only line-start literal task registrations, or Groovy task
                    // declarations. Dynamic/plugin tasks are not enumerated.
                    val literal=Regex("""^\s*tasks\.(?:register|create)\s*\(\s*["']([A-Za-z][A-Za-z0-9_-]{0,38})["']\s*\)""")
                    val groovy=Regex("""^\s*task\s+([A-Za-z][A-Za-z0-9_-]{0,38})\s*(?:\{|$)""")
                    var block=false
                    manifest.text.lineSequence().filter{it.length<=2048}.mapNotNull{line->
                        val trimmed=line.trimStart()
                        if(block){if("*/" in trimmed)block=false;null}
                        else if(trimmed.startsWith("/*")){block="*/" !in trimmed;null}
                        else if(trimmed.startsWith("//"))null
                        else literal.find(line)?.groupValues?.get(1)?:if(name=="build.gradle")groovy.find(line)?.groupValues?.get(1) else null
                    }.distinct().take(TASK_COUNT_LIMIT).forEach{target->
                        add(target,"Gradle "+target,"gradle",listOf("--offline","--console=plain",target))
                        val wrapper=File(folder,"gradlew")
                        if(wrapper.absoluteFile==wrapper.canonicalFile&&Files.isRegularFile(wrapper.toPath(),LinkOption.NOFOLLOW_LINKS))
                            add(target,"Wrapper "+target,"bash",listOf("./gradlew","--offline","--console=plain",target))
                    }
                }
            }
        }catch(cancel:InterruptedException){throw cancel}
        catch(error:Exception){notes+="$name was unreadable, invalid or unsafe; skipped."}
    }
    if(existing.isEmpty())notes+="No supported task manifests in this directory."
    if(tasks.size>=TASK_COUNT_LIMIT)notes+="Candidate limit reached; additional targets omitted."
    return TerminalTaskDiscoveryReport(tasks,notes)
}

internal fun terminalDiscoveredRun(task:TerminalDiscoveredTask):TerminalRunConfig=
    TerminalRunConfig(newTerminalRunId(),task.step.label,terminalStepNeedsNetwork(task.step),listOf(task.step),task.origin).also{validateTerminalRunConfig(it)}

/** Before saving or starting a discovered task, rescan the selected folder and match
 * the actual bounded literal candidate, with exact manifest digest. Changing a script
 * under the same name requires a new explicit discovery/import review. Manual profiles
 * have no such provenance claim. */
internal fun verifyTerminalTaskOrigin(config:TerminalRunConfig,root:File){
    val origin=config.origin?:return
    validateTerminalTaskOrigin(origin)
    require(config.steps.size==1){"Discovered tasks have one reviewed invocation"}
    val step=config.steps.single()
    val directory=origin.path.substringBeforeLast('/',"")
    require(step.directory==directory){"Discovered task directory changed; create a manual configuration instead"}
    val current=discoverTerminalProjectTasks(root,directory).tasks.any{
        it.origin==origin&&it.step.copy(timeoutSeconds=step.timeoutSeconds,label=step.label)==step
    }
    require(current){"Task manifest or invocation changed. Rediscover and review it before saving or running."}
}
