package com.astracode.app

import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.*

internal enum class DeployStage(val title:String) { BUILD("Build"),TEST("Test"),ARTIFACT("Verify artifact"),DEPLOY("Deploy"),SMOKE("Smoke check") }
internal val defaultDeployEdges=listOf(emptySet(),setOf(1),setOf(1),setOf(2,3),setOf(4))
internal data class DeploymentPipeline(
    val name:String,val environment:FlagEnvironment,val target:String,val build:String,val test:String,
    val artifact:String,val deploy:String,val smoke:String,val dependencies:List<Set<Int>> = defaultDeployEdges
) {
    fun validate() {
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9 _-]{0,49}")))
        require(target.isNotBlank() && target.length<=150 && cleaned(target)==target && target.none(Char::isISOControl))
        require(listOf(build,test,deploy,smoke).all{it.isNotBlank() && it.length<=1800 && cleaned(it)==it && '\u0000' !in it})
        checkedOutput(artifact)
        require(dependencies.size==DeployStage.entries.size)
        dependencies.forEachIndexed{index,items->require(items.all{it in 1..index})}
        fun closure(step:Int):Set<Int> = dependencies[step-1].flatMap{listOf(it)+closure(it)}.toSet()
        require(1 in closure(3) && closure(4).containsAll(setOf(1,2,3)) && 4 in closure(5)) {
            "Deployment must depend on build, tests and fresh artifact verification; smoke check must depend on deployment."
        }
    }
    fun graph()=DeployStage.entries.mapIndexed{index,stage-> FlowNode(stage.title,"",dependencies[index],true)}
    fun encode():String {
        validate()
        return JSONObject().put("name",name).put("environment",environment.name).put("target",target).put("build",build)
            .put("test",test).put("artifact",artifact).put("deploy",deploy).put("smoke",smoke)
            .put("dependencies",JSONArray(dependencies.map{JSONArray(it.sorted())})).toString()
    }
    companion object {
        fun decode(raw:String):DeploymentPipeline {
            require(raw.length<=15000)
            val exact=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid deployment pipeline.")
            require(exact.keys==setOf("name","environment","target","build","test","artifact","deploy","smoke","dependencies"))
            fun text(key:String)=exact[key] as? String ?:error("Invalid pipeline $key.")
            val edges=exact["dependencies"] as? List<*> ?:error("Invalid deployment dependencies.")
            val dependencies=edges.map { row ->
                val values=row as? List<*> ?:error("Invalid dependency list.")
                val ids=values.map{(it as? java.math.BigDecimal)?.intValueExact() ?:error("Invalid stage number.")}
                require(ids.distinct().size==ids.size);ids.toSet()
            }
            return DeploymentPipeline(text("name"),FlagEnvironment.valueOf(text("environment")),text("target"),text("build"),text("test"),
                text("artifact"),text("deploy"),text("smoke"),dependencies).also{it.validate()}
        }
    }
}
internal suspend fun runDeploymentDag(pipeline:DeploymentPipeline,status:suspend (DeployStage,String)->Unit,
                                      execute:suspend (DeployStage)->Unit) {
    pipeline.validate()
    val passed=mutableSetOf<Int>()
    DeployStage.entries.forEachIndexed { index,stage->
        currentCoroutineContext().ensureActive()
        require(passed.containsAll(pipeline.dependencies[index]))
        status(stage,"Running")
        try {
            execute(stage)
            passed+=index+1
            status(stage,"Passed")
        } catch(cancelled:CancellationException){throw cancelled}
        catch(error:Exception){status(stage,"Failed / review");throw error}
    }
}
internal suspend fun DevelopmentRun.executeDeploymentPipeline(pipeline:DeploymentPipeline):String {
    com.astracode.connectors.AstraOfflineNetwork.requireOnline()
    pipeline.validate()
    require(ChatTool.TERMINAL in enabled())
    require(!pending && !dirty()){"Recover pending transactions or save open drafts first."}
    val root=projectRoot()
    val env=EnvironmentProfiles.read(benchSettings).profiles.getValue(pipeline.environment)
    val environmentScript=env.publicScript()+env.privateReferencesScript()
    check(gate.review("Run reviewed deployment pipeline?",
        pipeline.name+" · "+pipeline.environment.name+" · "+pipeline.target+
            "\nBuild: "+pipeline.build+"\nTest: "+pipeline.test+"\nArtifact: "+pipeline.artifact+
            "\nDeploy: "+pipeline.deploy+"\nSmoke: "+pipeline.smoke+
            "\nPublic config variable names: "+env.values.toSortedMap().entries.joinToString { it.key+"="+it.value }+
            "\nSecret environment references (names only): "+env.references.toSortedMap().entries.joinToString { it.key+"<-"+it.value }+
            "\nDeployment receives a separate exact approval after tests and verified fresh artifact. No automatic retry or rollback.","Run local prerequisite checks"))
    val source=withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}
    val statuses=DeployStage.entries.associateWith{"Pending"}.toMutableMap()
    var artifactSha="";var artifactSize=0L
    val started=System.currentTimeMillis()
    val digest=contentId(pipeline.encode().toByteArray())
    suspend fun receipt()=withContext(Dispatchers.IO) {
        records.save("deployment-run",mapOf("name" to pipeline.name,"environment" to pipeline.environment.name,
            "target" to pipeline.target,"pipeline" to digest,"source" to source,"artifact" to pipeline.artifact,
            "sha256" to artifactSha,"bytes" to artifactSize.toString(),"started" to started.toString(),
            "updated" to System.currentTimeMillis().toString())+statuses.mapKeys{"stage."+it.key.name})
    }
    receipt()
    suspend fun verifiedArtifact():Pair<String,Long> = withContext(Dispatchers.IO) {
        val current=sourceFingerprint(projectSources(storage))
        require(current==source){"Checked source changed during prerequisites. Review and restart before deployment."}
        val file=freshFile(root,pipeline.artifact,started)
        file.inputStream().use{digestStream(it)} to file.length()
    }
    try {
        runDeploymentDag(pipeline,{stage,state->statuses[stage]=state;receipt()}) { stage->
            require(ChatTool.TERMINAL in enabled()){"Terminal scope disabled; deployment stopped."}
                when(stage) {
                    DeployStage.BUILD->check(command(environmentScript+pipeline.build,privateOutput=true).ok){"Build exited nonzero."}
                    DeployStage.TEST->check(command(environmentScript+pipeline.test,privateOutput=true).ok){"Tests exited nonzero."}
                    DeployStage.ARTIFACT->{
                        val actual=verifiedArtifact();artifactSha=actual.first;artifactSize=actual.second
                    }
                    DeployStage.DEPLOY->{
                        require(verifiedArtifact()==(artifactSha to artifactSize)){"Artifact changed after verification; no deploy."}
                        check(gate.review("Execute external deployment command?",
                            pipeline.environment.name+" · "+pipeline.target+"\nVerified artifact "+pipeline.artifact+"\nSHA-256: "+artifactSha+
                                "\nExact deployment command:\n"+pipeline.deploy+
                                "\nMay change the external deployment. Existing changes cannot be automatically undone. Environment configuration names as reviewed.","Execute deployment"))
                        require(verifiedArtifact()==(artifactSha to artifactSize)){"Artifact changed while approval was pending; no deploy."}
                        check(commandOnline(environmentScript+pipeline.deploy,privateOutput=true).ok){"Deployment command did not exit successfully. External effects may have occurred."}
                    }
                    DeployStage.SMOKE->check(commandOnline(environmentScript+pipeline.smoke,privateOutput=true).ok){"Smoke command failed. Deployment may already have occurred."}
                }

        }
    } finally {
        withContext(NonCancellable){if(statuses.values.any{it=="Running"}) {
            statuses.keys.toList().forEach{stage->if(statuses[stage]=="Running")statuses[stage]="Interrupted / outcome uncertain"};receipt()
        }}
    }
    return "Deployment pipeline checks exited successfully · artifact "+pipeline.artifact+" SHA-256 "+artifactSha+
        ". Deploy and smoke commands reported exit 0; actual remote state is only as verified by the user-defined smoke command."
}
