package com.astracode.app

internal const val INSIGHT_BEGIN="ASTRA_DEPENDENCY_INSIGHT_BEGIN"
internal const val INSIGHT_END="ASTRA_DEPENDENCY_INSIGHT_END"
internal data class DependencyInsightEvidence(val module:String,val configuration:String,val artifact:String,val selected:Set<String>,
    val requested:Set<String>,val selectionReasons:List<String>,val unresolved:Boolean,val found:Boolean,val sourceHash:String,val report:String) {
    val observedVersions get()=(selected+requested).sorted()
    val conflict get()=found && (observedVersions.size>1 || selectionReasons.any { it.contains("conflict",true) })
}
private val insightArtifact=Regex("[A-Za-z0-9_.-]{1,100}:[A-Za-z0-9_.-]{1,100}")
private val insightVersion=Regex("[A-Za-z0-9][A-Za-z0-9_.+-]{0,89}")
private fun fixedInsightVersion(value:String)=value.takeIf { it.matches(insightVersion) && !it.endsWith(".+") &&
    !it.contains("SNAPSHOT",true) && !it.startsWith("latest.",true) }

internal fun dependencyInsightCommand(module:String,configuration:String,artifact:String,wrapper:Boolean):String {
    require(module.matches(Regex("[A-Za-z0-9_-]{1,60}")) && configuration.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,79}")) && artifact.matches(insightArtifact))
    val executable=if(wrapper)"sh gradlew" else "gradle"
    return "printf '\\n$INSIGHT_BEGIN\\n'; $executable --offline --no-daemon --console=plain --max-workers=2 :$module:dependencyInsight --dependency $artifact --configuration $configuration; astra_insight_exit=\$?; printf '\\n$INSIGHT_END\\n'; exit \"\$astra_insight_exit\""
}
internal fun parseDependencyInsight(output:String,module:String,configuration:String,artifact:String,sourceHash:String):DependencyInsightEvidence {
    dependencyInsightCommand(module,configuration,artifact,true)
    require(sourceHash.matches(Regex("[a-f0-9]{64}")) && output.length<=524288)
    val lines=output.lineSequence().map{it.trimEnd()}.toList()
    require(lines.count{it==INSIGHT_BEGIN}==1 && lines.count{it==INSIGHT_END}==1)
    val begin=lines.indexOf(INSIGHT_BEGIN);val end=lines.indexOf(INSIGHT_END);require(begin<end)
    val body=lines.subList(begin+1,end)
    require(body.any{it.startsWith("BUILD SUCCESSFUL")})
    val selected=linkedSetOf<String>();val requested=linkedSetOf<String>();val reasons=linkedSetOf<String>()
    var unresolved=false;var found=false
    for(line in body) {
        val trimmed=line.trim()
        if(trimmed.startsWith("$artifact:") || trimmed.startsWith("$artifact ->")) {
            found=true
            if(trimmed.contains("FAILED")){unresolved=true;continue}
            val descriptor=trimmed.substringBefore(" (").split(" -> ")
            val left=descriptor.first().removePrefix(artifact).removePrefix(":").trim()
            fixedInsightVersion(left)?.let { requested+=it }
            val chosen=if(descriptor.size==1)left else if(descriptor.size==2)descriptor[1].trim().removePrefix("$artifact:") else ""
            val version=fixedInsightVersion(chosen)
            if(version==null)unresolved=true else selected+=version
        } else if(trimmed.startsWith("- ") && listOf("conflict resolution","constraint","forced","selected by rule").any { trimmed.contains(it,true) })
            reasons+=cleaned(trimmed).take(240)
    }
    if(found && selected.size!=1)unresolved=true
    val safe=cleaned(body.joinToString("\n")).take(20000)
    return DependencyInsightEvidence(module,configuration,artifact,selected,requested,reasons.take(20),unresolved,found,sourceHash,safe)
}
