package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.*

internal enum class OfflineAction(val label:String) {
    GIT_CHECKPOINT("Verify clean local Git checkpoint"), CHECK("Scan merge markers"), FORMAT_JSON("Format JSON"), REPAIR_JSON("Repair recognized JSON trailing comma"), GRADLE_TEST("Gradle unit tests (offline)"),
    GRADLE_APK("Gradle debug APK (offline)"), PYTHON_TEST("Python unit tests"), NODE_TEST("Node tests"),
    SCRIPT("Reviewed local shell script")
}
internal data class OfflineNode(val action:OfflineAction,val argument:String="",val after:Set<Int> = emptySet())
internal data class OfflineRecipe(val name:String,val nodes:List<OfflineNode>) {
    fun validate(){
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9 _.-]{0,59}")) && nodes.size in 1..12)
        nodes.forEachIndexed{index,node->
            require(node.after.all{it in 1..index})
            when(node.action){
                OfflineAction.FORMAT_JSON,OfflineAction.REPAIR_JSON->{WorkspaceSafety.validatePath(node.argument);require(node.argument.endsWith(".json",true)&&isAiWorkspaceTextFile(node.argument))}
                OfflineAction.SCRIPT->require(node.argument.isNotBlank()&&node.argument.length<=1024&&'\u0000' !in node.argument&&cleaned(node.argument)==node.argument)
                else->require(node.argument.isEmpty())
            }
        }
    }
    fun graph()=nodes.map{FlowNode(it.action.label,it.argument,it.after,true)}
    fun encode():String{
        validate()
        return JSONObject().put("format","astra-offline-flow-1").put("name",name).put("nodes",JSONArray(nodes.map{
            JSONObject().put("action",it.action.name).put("input",it.argument).put("after",JSONArray(it.after.sorted()))
        })).toString()
    }
    companion object{
        fun decode(raw:String):OfflineRecipe{
            require(raw.length<=24000 && raw==cleaned(raw))
            val root=ContractJson(raw,24000).parse() as? Map<*,*>?:error("Invalid workflow")
            require(root.keys==setOf("format","name","nodes") && root["format"]=="astra-offline-flow-1")
            val rows=root["nodes"] as? List<*>?:error("Invalid workflow nodes")
            require(rows.size in 1..12)
            val nodes=rows.map{
                val row=it as? Map<*,*>?:error("Invalid node")
                require(row.keys==setOf("action","input","after"))
                val dependencies=(row["after"] as? List<*>?:error("Invalid dependencies")).map{
                    (it as? java.math.BigDecimal)?.intValueExact()?:error("Invalid dependency number")
                }
                require(dependencies.distinct().size==dependencies.size)
                OfflineNode(OfflineAction.valueOf(row["action"] as? String?:error("Invalid action")),
                    row["input"] as? String?:error("Invalid input"),dependencies.toSet())
            }
            return OfflineRecipe(root["name"] as? String?:error("Invalid name"),nodes).also{it.validate()}
        }
    }
}

internal fun formatOfflineJson(raw:String):String{
    // Strict parser rejects duplicate keys and malformed/unbounded JSON.
    // Preserve all literal token spellings and string escapes; change only
    // insignificant whitespace, then prove semantic equality by reparse.
    val original=ContractJson(raw).parse()
    val tokens=mutableListOf<String>()
    var start=0
    while(start<raw.length){
        val c=raw[start]
        if(c in " \n\r\t"){start++;continue}
        var end=start+1
        if(c=='"'){
            while(end<raw.length){
                val ch=raw[end++]
                if(ch=='\\')end++
                else if(ch=='"')break
            }
        }else if(c !in "{}[],:"){
            while(end<raw.length && raw[end] !in "{}[],: \n\r\t")end++
        }
        tokens+=raw.substring(start,end)
        start=end
    }
    var depth=0
    val result=StringBuilder()
    fun line(){result.append('\n');repeat(depth){result.append("  ")}}
    tokens.forEachIndexed{index,token->
        val next=tokens.getOrNull(index+1)
        val previous=tokens.getOrNull(index-1)
        when(token){
            "{","["->{result.append(token);depth++;if(next !in listOf("}","]"))line()}
            "}","]"->{depth--;if(previous !in listOf("{","["))line();result.append(token)}
            ","->{result.append(',');line()}
            ":"->result.append(": ")
            else->result.append(token)
        }
        require(result.length<=524288){"Formatted JSON exceeds editor limit"}
    }
    result.append('\n')
    val formatted=result.toString()
    require(formatted.toByteArray(Charsets.UTF_8).size<=524288 && ContractJson(formatted).parse()==original)
    return formatted
}

internal fun offlineMergeMarkers(sources:Map<String,String>):List<String>{
    val marker=Regex("^(<{7}|={7}|>{7})(?:\\s.*)?$")
    return sources.toSortedMap().flatMap{(path,source)->
        source.lineSequence().withIndex().filter{marker.matches(it.value)}.map{path+":"+(it.index+1)}.take(30).toList()
    }.take(200)
}

internal fun cachedOfflineGradleCommand(version:String?,task:String):String{
    requireNotNull(version){"Pin a supported exact Gradle wrapper version and install/cache that distribution before running."}
    require(task.matches(Regex(":(?:[A-Za-z0-9_-]+:)+(?:testDebugUnitTest|assembleDebug)"))){"Unsupported local Gradle task."}
    val d='$'
    // Resolve exact installed local distribution; never invoke gradlew,
    // which can bootstrap a network download before --offline.
    return pocketGradleChooser(version)+"\nsh \"${d}astra_gradle\" --offline --no-daemon --max-workers=2 "+task
}
internal fun offlineNodeCommand(action:OfflineAction,input:String,gradleVersion:String?=null):String=when(action){
    OfflineAction.GRADLE_TEST->cachedOfflineGradleCommand(gradleVersion,":app:testDebugUnitTest")
    OfflineAction.GRADLE_APK->cachedOfflineGradleCommand(gradleVersion,":app:assembleDebug")
    OfflineAction.PYTHON_TEST->"python -m unittest discover"
    OfflineAction.NODE_TEST->"npm_config_offline=true npm test"
    OfflineAction.SCRIPT->input
    else->error("This is an in-app operation, not a shell command")
}
internal fun offlineJsonReviewText(revision:Revision,rule:String):String{
    val before=requireNotNull(revision.before)
    val after=requireNotNull(revision.after)
    return rule+"\nExact saved path: "+revision.path+"\nBefore SHA-256: "+contentId(before.toByteArray(Charsets.UTF_8))+
        "\nAfter SHA-256: "+contentId(after.toByteArray(Charsets.UTF_8))+
        "\nBefore/after UTF-8 bytes: "+before.toByteArray(Charsets.UTF_8).size+" / "+after.toByteArray(Charsets.UTF_8).size+
        "\nPreview is bounded and may omit later changes; exact before/after text is bound by these digests and stale-content checks.\n"+revision.diff()
}
internal fun offlineBlocked(node:OfflineNode,states:Map<Int,String>)=node.after.any{states[it]!="PASS"}
internal fun offlineTriggerChanged(previous:String?,current:String)=previous!=null && previous!=current
internal fun offlineRecipeSummary(recipe:OfflineRecipe)=recipe.nodes.mapIndexed{i,n->
    (i+1).toString()+" "+n.action.label+(if(n.argument.isBlank())"" else "\n"+n.argument)+
    (if(n.after.isEmpty())"" else "\nRequires: "+n.after.sorted().joinToString())
}.joinToString("\n\n")

internal suspend fun DevelopmentRun.executeOfflineRecipe(recipe:OfflineRecipe):String{
    recipe.validate()
    check(latest?.invoke()?.privateProject==true && !dirty() && !pending)
    authorize(ChatTool.READ,"Read eligible saved files for offline workflow")
    val before=readSources()
    val requiresGradle=recipe.nodes.any{it.action in setOf(OfflineAction.GRADLE_TEST,OfflineAction.GRADLE_APK)}
    val gradleVersion=if(requiresGradle)requireNotNull(pocketGradleVersion(before["gradle/wrapper/gradle-wrapper.properties"].orEmpty())){"Pin an exact supported Gradle wrapper version before running cached-only local workflow."}else null
    val planned=sourceFingerprint(before)
    val checkedInputs=withContext(Dispatchers.IO){artifactInputFingerprint(projectRoot()).digest}
    check(gate.review("Run reviewed local workflow?",offlineRecipeSummary(recipe)+
        "\n\nSource: "+planned.take(16)+"\nNo model/API call. Gradle/npm use offline flags; installed wrappers, plugins, tests and shell scripts are trusted code and may still use the device network. Enable airplane mode for a hard offline test; no downloads are initiated by AstraCode.","Run locally"))
    check(sourceFingerprint(readSources())==planned && !dirty()){"Source changed during review"}
    val states=linkedMapOf<Int,String>()
    val slot="offline-flow-last"
    val digest=contentId(recipe.encode().toByteArray(Charsets.UTF_8))
    var checkpointHead=""
    var verifiedSource=""
    val completedActions=mutableListOf<OfflineAction>()
    suspend fun persist(phase:String){
        withContext(NonCancellable+Dispatchers.IO){
            records.save(slot,mapOf("name" to recipe.name,"digest" to digest,"phase" to phase,
                "source" to planned,"verifiedSource" to verifiedSource,"head" to checkpointHead,"actions" to completedActions.joinToString(","){it.name},"time" to System.currentTimeMillis().toString())+
                states.mapKeys{"node-"+it.key})
        }
    }
    persist("RUNNING")
    try{
        recipe.nodes.forEachIndexed{index,node->
            currentCoroutineContext().ensureActive()
            val id=index+1
            if(offlineBlocked(node,states)){states[id]="BLOCKED";persist("RUNNING");return@forEachIndexed}
            states[id]="RUNNING";persist("RUNNING")
            when(node.action){
                OfflineAction.GIT_CHECKPOINT->{
                    require(ChatTool.TERMINAL in enabled())
                    check(gate.review("Inspect clean local Git checkpoint?","Read exact HEAD and local status only. No commit, stage, fetch or push.","Inspect"))
                    val result=command("test -z \"$(git status --porcelain --untracked-files=normal)\" && git rev-parse HEAD",privateOutput=true)
                    checkpointHead=result.text.lineSequence().map(String::trim).singleOrNull{it.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}"))}.orEmpty()
                    states[id]=if(result.ok&&checkpointHead.isNotBlank())"PASS" else "FAIL"
                }
                OfflineAction.CHECK->{
                    val found=offlineMergeMarkers(readSources())
                    states[id]=if(found.isEmpty())"PASS" else "FAIL"
                    if(found.isNotEmpty())event("Local merge markers · "+found.take(10).joinToString())
                }
                OfflineAction.FORMAT_JSON,OfflineAction.REPAIR_JSON->{
                    check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode before formatting"}
                    val current=withContext(Dispatchers.IO){projectText(storage,node.argument)}?:error("JSON file not found")
                    val formatted=withContext(Dispatchers.Default){if(node.action==OfflineAction.FORMAT_JSON)formatOfflineJson(current) else repairOfflineJsonTrailingComma(current)?:error("No supported trailing-comma repair for this saved JSON") }
                    if(current!=formatted){
                        val revision=Revision(node.argument,current,formatted)
                        check(gate.review("Apply reviewed deterministic JSON change?",offlineJsonReviewText(revision,if(node.action==OfflineAction.FORMAT_JSON)"Only insignificant JSON whitespace changes." else "Remove recognized trailing commas and verify strict JSON."),"Apply"))
                        checkpoint()
                        applyBatch(listOf(revision),true)
                    }
                    states[id]="PASS"
                }
                else->{
                    // Always review exact executable code afresh, including imported scripts.
                    if(node.action in setOf(OfflineAction.GRADLE_TEST,OfflineAction.GRADLE_APK)){
                        val current=readSources()
                        require(pocketGradleVersion(current["gradle/wrapper/gradle-wrapper.properties"].orEmpty())==gradleVersion){"Pinned Gradle version changed after review."}
                    }
                    val cmd=offlineNodeCommand(node.action,node.argument,gradleVersion)
                    require(ChatTool.TERMINAL in enabled())
                    check(gate.review("Run trusted local command?",cmd+"\nMay use the network if the trusted project code does so.","Run"))
                    val priorArtifact=if(node.action==OfflineAction.GRADLE_APK)withContext(Dispatchers.IO){
                        val file=java.io.File(projectRoot(),"app/build/outputs/apk/debug/app-debug.apk")
                        if(file.isFile&&file.canonicalFile==file.absoluteFile&&file.length() in 1..128L*1024*1024)file.lastModified() to file.inputStream().use{digestStream(it)} else null
                    }else null
                    val start=System.currentTimeMillis()
                    val result=command(cmd)
                    states[id]=if(result.ok){
                        if(node.action==OfflineAction.GRADLE_APK){
                            val root=projectRoot()
                            val artifact=withContext(Dispatchers.IO){
                                val file=freshFile(root,"app/build/outputs/apk/debug/app-debug.apk",start)
                                require(file.length() in 1..128L*1024*1024)
                                verifyReturnedBuildArchive(file,"apk")
                                val digest=file.inputStream().use{digestStream(it)}
                                require(priorArtifact==null||priorArtifact.first!=file.lastModified()||priorArtifact.second!=digest){"Debug APK not refreshed by observed build"}
                                digest
                            }
                            event("Fresh local debug APK SHA-256 · "+artifact)
                        }
                        "PASS"
                    }else "FAIL"
                }
            }
            if(states[id]=="PASS")completedActions+=node.action
            persist("RUNNING")
        }
        if(states.values.all{it=="PASS"}){
            val finalInputs=withContext(Dispatchers.IO){artifactInputFingerprint(projectRoot()).digest}
            if(checkpointHead.isNotBlank()&&finalInputs==checkedInputs){
                val identity=command("test -z \"$(git status --porcelain --untracked-files=normal)\" && git rev-parse HEAD",privateOutput=true)
                if(identity.ok&&checkpointHead in identity.text.lineSequence().map(String::trim))verifiedSource=finalInputs
            }
            persist("COMPLETED")
        }else persist("FAILED")
    }catch(e:CancellationException){persist("INTERRUPTED");throw e}
    catch(e:Exception){persist("FAILED");throw e}
    return recipe.name+"\n"+recipe.nodes.mapIndexed{i,n->(i+1).toString()+" "+n.action.label+" · "+states[i+1]}.joinToString("\n")+
        "\nNo production publication. Use Release signing → Require matching verified local workflow to prepare the checked release after committing any reviewed formatting/repair."
}

internal fun verifiedOfflineReleaseWorkflow(receipt:Map<String,String>,head:String,source:String):Boolean{
    val actions=receipt["actions"].orEmpty().split(',')
    val key=listOf("GIT_CHECKPOINT","CHECK","GRADLE_TEST","GRADLE_APK")
    val positions=key.map{actions.indexOf(it)}
    return receipt["phase"]=="COMPLETED"&&receipt["head"]==head&&receipt["verifiedSource"]==source&&
        head.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}"))&&source.matches(Regex("[a-f0-9]{64}"))&&
        positions.all{it>=0}&&positions.zipWithNext().all{it.first<it.second}
}
