package com.astracode.app

internal const val API_WORKFLOW_STEP="Saved API sequence"
internal data class SavedApiWorkflowPlan(val origin:String,val requests:List<RequestStep>,val digest:String) {
    fun node(after:Set<Int>)=FlowNode(API_WORKFLOW_STEP,digest,after,true,apiSequence=true)
}

internal fun savedApiWorkflowPlan(settings:Map<String,String>):SavedApiWorkflowPlan? {
    val raw=settings["requests"] ?: return null
    val origin=settings["apiOrigin"]?.let(::httpsRoot) ?:return null
    if(raw=="[]")return null
    require(raw.length<=150000 && raw==cleaned(raw) &&
        !Regex("(?i)(password|access_token|api[_-]?key|authorization|secret)").containsMatchIn(raw)) {
        "Remove sensitive request values before adding a saved API sequence to a workflow."
    }
    val steps=parseRequests(raw)
    require(steps.isNotEmpty())
    return SavedApiWorkflowPlan(origin,steps,contentId((origin+"\n"+raw).toByteArray()))
}

internal fun checkedApiWorkflowPlan(nodes:List<FlowNode>,settings:Map<String,String>):SavedApiWorkflowPlan? {
    val api=nodes.filter { it.apiSequence }
    if(api.isEmpty())return null
    val plan=requireNotNull(savedApiWorkflowPlan(settings)) { "Save an API sequence in Services first." }
    require(api.all { it.argument==plan.digest }) { "Saved API sequence changed. Remove the stale node and add it again." }
    require(api.size*plan.requests.size<=24) { "Use at most 24 external requests in one workflow." }
    return plan
}
