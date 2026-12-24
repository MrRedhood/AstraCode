package com.astracode.app

import android.content.SharedPreferences
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiWorker
import com.astracode.connectors.providerEndpointDisplay
import com.astracode.connectors.providerEndpointIdentity

/** Saved key binding is not itself permission to redirect source from a previously
 * selected route. A primary custom route must still be that exact reviewed choice. */
internal fun requirePrimaryDevelopmentRoute(
    prefs:SharedPreferences,selected:ChatRoute,capturedBase:String,
    hasBoundCredential:(AiProvider,String)->Boolean
):String{
    if(selected.cli!=null||!selected.provider.customEndpoint)return capturedBase
    val current=ChatRoute.read(prefs)
    val actual=runCatching{providerEndpointIdentity(selected.provider,capturedBase)}.getOrNull()
    val configured=runCatching{providerEndpointIdentity(selected.provider,prefs.getString("base_url_"+selected.provider.id,"").orEmpty())}.getOrNull()
    check(actual!=null&&actual==configured&&selected.reviewedEndpointId==actual&&
        current.id==selected.id&&current.model==selected.model&&current.reviewedEndpointId==actual&&
        !chatRouteEndpointReviewRequired(prefs,null,selected)){
        "Custom development route changed or was not reviewed. Select its exact model and HTTPS endpoint again before sending."
    }
    check(hasBoundCredential(selected.provider,capturedBase)){"The saved custom API key is not confirmed for this reviewed development endpoint."}
    return capturedBase
}

internal fun sameReviewedWorkerRoute(a:AiWorker,b:AiWorker):Boolean{
    if(a.role!=b.role||a.provider!=b.provider||a.model!=b.model)return false
    if(!a.provider.customEndpoint)return a==b
    return runCatching{providerEndpointIdentity(a.provider,a.baseUrl)==providerEndpointIdentity(b.provider,b.baseUrl)}.getOrDefault(false)
}

/** Workers are approved separately with their endpoint shown in the per-run
 * or per-request review. A changed configured route or unbound key stops the
 * dispatch, never silently substituting another endpoint/model. */
internal fun requireWorkerDevelopmentRoute(
    prefs:SharedPreferences,worker:AiWorker,reviewed:Collection<AiWorker>,
    hasBoundCredential:(AiProvider,String)->Boolean
):String{
    if(!worker.provider.customEndpoint)return worker.baseUrl
    val actual=runCatching{providerEndpointIdentity(worker.provider,worker.baseUrl)}.getOrNull()
    val current=runCatching{providerEndpointIdentity(worker.provider,prefs.getString("base_url_"+worker.provider.id,"").orEmpty())}.getOrNull()
    check(actual!=null&&actual==current&&reviewed.any{sameReviewedWorkerRoute(it,worker)}&&
        configuredWorkers(prefs).any{sameReviewedWorkerRoute(it,worker)}){
        "Reviewed custom worker endpoint or model changed. Review the configured model team again. No replacement request was sent."
    }
    check(hasBoundCredential(worker.provider,worker.baseUrl)){"The saved custom API key is not confirmed for this reviewed worker endpoint."}
    return worker.baseUrl
}

internal fun developmentRouteLabel(provider:AiProvider,model:String,base:String):String=
    provider.displayName+" / "+model+(if(provider.customEndpoint)" · "+providerEndpointDisplay(provider,base) else "")

/** Slash launch opens the mission page; carry the already-reviewed thread route
 * into the global route the DevelopmentRun will freeze. Never establish a new
 * custom endpoint review or replace an existing stale binding on behalf of chat. */
internal fun persistReviewedChatMissionRoute(prefs:SharedPreferences,thread:String?,selected:ChatRoute):Boolean{
    if(chatRouteEndpointReviewRequired(prefs,thread,selected))return false
    selected.persist(prefs,thread)
    return true
}
