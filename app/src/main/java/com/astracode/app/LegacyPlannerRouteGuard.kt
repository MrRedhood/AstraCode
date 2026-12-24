package com.astracode.app

import android.content.SharedPreferences
import com.astracode.connectors.AiProvider
import com.astracode.connectors.providerEndpointIdentity
import com.astracode.connectors.safeProviderModelId
import java.security.MessageDigest

private fun legacyReviewKey(thread:String?)=if(thread==null)"legacy_planner_review_new" else "legacy_planner_review_thread_"+thread
private fun legacyReviewId(provider:AiProvider,model:String,endpointId:String)=
    MessageDigest.getInstance("SHA-256").digest((provider.id+"\u0000"+model+"\u0000"+endpointId).toByteArray(Charsets.UTF_8))
        .joinToString(""){"%02x".format(it.toInt() and 255)}

/** The legacy workspace planner is a separate dispatch path. It may not
 * inherit a route approved for a different custom endpoint or conversation. */
internal fun legacyPlannerRouteReviewed(prefs:SharedPreferences,thread:String?,provider:AiProvider,model:String,base:String):Boolean{
    if(!provider.customEndpoint)return true
    if(!safeProviderModelId(model))return false
    val exact=runCatching{providerEndpointIdentity(provider,base)}.getOrNull()?:return false
    val reviewed=ChatRoute.read(prefs,thread)
    return reviewed.cli==null&&reviewed.provider==provider&&reviewed.model==model&&
        reviewed.reviewedEndpointId==exact&&!chatRouteEndpointReviewRequired(prefs,thread,reviewed)&&
        prefs.getString(legacyReviewKey(thread),null)==legacyReviewId(provider,model,exact)
}

/** Only call from the visible explicit endpoint/model review action. */
internal fun reviewLegacyPlannerRoute(prefs:SharedPreferences,thread:String?,provider:AiProvider,model:String,base:String):ChatRoute{
    require(provider.customEndpoint&&safeProviderModelId(model.trim())){"Choose a valid endpoint and model."}
    val exact=providerEndpointIdentity(provider,base)
    check(prefs.edit().putString("base_url_"+provider.id,base.trim()).commit()){"Could not save reviewed endpoint."}
    return ChatRoute(provider,model.trim(),reviewedEndpointId=exact).withReviewedEndpoint(prefs).also{route->
        route.persist(prefs,thread)
        check(prefs.edit().putString(legacyReviewKey(thread),legacyReviewId(provider,route.model,exact)).commit()){"Could not save exact route review."}
    }
}

/** Carry only the exact approved route to the newly-created conversation. */
internal fun transferReviewedLegacyPlannerRoute(prefs:SharedPreferences,from:String?,to:String,provider:AiProvider,model:String,base:String){
    check(legacyPlannerRouteReviewed(prefs,from,provider,model,base)){"The reviewed route changed."}
    val exact=providerEndpointIdentity(provider,base)
    ChatRoute(provider,model,reviewedEndpointId=exact).persist(prefs,to)
    check(prefs.edit().putString(legacyReviewKey(to),legacyReviewId(provider,model,exact)).commit()){"Could not retain exact route review."}
}

internal fun legacyPlannerSecondaryRoutesAllowed(enabled:Boolean,providerIds:List<String>,workers:List<AiProvider>):Boolean=
    (!enabled||providerIds.none{AiProvider.fromId(it).customEndpoint})&&workers.none{it.customEndpoint}
