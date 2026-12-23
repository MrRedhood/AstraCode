package com.astracode.app

import com.astracode.connectors.AiWorker
import com.astracode.connectors.AiModelCapabilities
import com.astracode.connectors.AiCapabilitySupport

internal data class MissionRoutingNeed(val inputTokens:Long,val outputLimit:Int,val contextTokens:Long,val complexity:String)
internal data class MissionRouteCandidate(val worker:AiWorker,val metadata:AiModelCapabilities,val primary:Boolean=false)
internal data class MissionRouteDecision(val candidate:MissionRouteCandidate,val need:MissionRoutingNeed,val costUsd:Double?)

internal fun missionRoutingNeed(prompt:String,message:String=prompt):MissionRoutingNeed {
    val input=(message.toByteArray().size+2L)/3
    val output=when {
        prompt.startsWith("Implement only") -> 12000
        prompt.startsWith("Plan this") -> 4000
        prompt.startsWith("Review the actual") -> 2500
        else -> 4000
    }
    val complexity=when {
        output==12000 || input>=10000 -> "High"
        input>=2500 || output>=4000 -> "Medium"
        else -> "Focused"
    }
    return MissionRoutingNeed(input,output,input+output+2000,complexity)
}
internal fun routingCandidateFits(candidate:MissionRouteCandidate,need:MissionRoutingNeed):Boolean {
    val capability=candidate.metadata
    require(capability.provider==candidate.worker.provider && capability.modelId==candidate.worker.model)
    val maxOutput=capability.maxOutputTokens
    return capability.supportsStreaming==AiCapabilitySupport.SUPPORTED &&
        (capability.contextWindowTokens ?:0)>=need.contextTokens &&
        (maxOutput==null || maxOutput>=need.outputLimit) &&
        (capability.inputModalities.isEmpty() || "text" in capability.inputModalities) &&
        (capability.outputModalities.isEmpty() || "text" in capability.outputModalities)
}
internal fun selectMissionRoute(prompt:String,need:MissionRoutingNeed,candidates:List<MissionRouteCandidate>,
    specialty:ProjectSpecialty?):MissionRouteDecision? {
    val qualified=candidates.filter { candidate ->
        routingCandidateFits(candidate,need) &&
            (candidate.primary || chooseWorker(prompt,listOf(candidate.worker),specialty)!=null)
    }
    val ranked=qualified.map { candidate ->
        MissionRouteDecision(candidate,need,candidate.metadata.pricing?.estimateCostUsd(need.inputTokens,need.outputLimit.toLong())?.takeIf { it.isFinite() })
    }.sortedWith(compareByDescending<MissionRouteDecision> {
        chooseWorker(prompt,listOf(it.candidate.worker),specialty)!=null
    }.thenBy { it.costUsd==null }.thenBy { it.costUsd ?: Double.MAX_VALUE }
        .thenByDescending { it.candidate.primary }
        .thenBy { it.candidate.worker.provider.id }.thenBy { it.candidate.worker.model })
    return ranked.firstOrNull()
}
