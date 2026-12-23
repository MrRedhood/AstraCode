package com.astracode.app

import com.astracode.connectors.AiProviderRequestException
import com.astracode.connectors.AiWorker
import com.astracode.connectors.providerOutageFallbackAllowed

internal const val MAX_MISSION_FALLBACKS=2
internal fun fallbackRole(worker:AiWorker):Boolean =
    Regex("(?i)\\b(fallback|failover)\\b").containsMatchIn(worker.role) && !dedicatedReviewRole(worker)

// Only explicit HTTP service-unavailability upstream responses. No authentication, policy,
// quota, rate-limit, TLS, ambiguous network error or partially completed stream fallback.
internal fun eligibleFailoverFailure(error:AiProviderRequestException):Boolean = providerOutageFallbackAllowed(error)

internal fun chooseAuthorizedFallback(workers:List<AiWorker>,failedProviderId:String):AiWorker? =
    workers.firstOrNull { fallbackRole(it) && it.provider.id!=failedProviderId }

internal data class FallbackCounter(val key:String,val used:Int=0) {
    init { require(key.matches(Regex("[a-f0-9]{64}")) && used in 0..MAX_MISSION_FALLBACKS) }
    fun next():FallbackCounter?=if(used>=MAX_MISSION_FALLBACKS)null else copy(used=used+1)
    fun encode()=mapOf("mission" to key,"used" to used.toString())
    companion object {
        fun restore(expected:String,record:Map<String,String>)=FallbackCounter(record.getValue("mission"),record.getValue("used").toInt())
            .also { require(it.key==expected) { "Fallback authorization counter belongs to another mission." } }
    }
}
