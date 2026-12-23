package com.astracode.app

internal enum class LocalWorkflowTrigger(val label:String){MANUAL("Manual start"),TIMER("One-time timer"),SOURCE_CHANGE("Saved source change"),WEBHOOK("Signed webhook")}
internal data class WorkflowTriggerDraft(val kind:LocalWorkflowTrigger=LocalWorkflowTrigger.MANUAL,val seconds:Int=60){
    init{require(seconds in 5..300)}
    fun encode()=kind.name+":"+seconds
    companion object{
        fun decode(raw:String?):WorkflowTriggerDraft{
            if(raw.isNullOrBlank())return WorkflowTriggerDraft()
            val parts=raw.split(':');require(parts.size==2)
            return WorkflowTriggerDraft(LocalWorkflowTrigger.valueOf(parts[0]),parts[1].toInt())
        }
    }
}
internal data class ArmedWorkflowIdentity(val graph:String,val agents:Map<String,String>,val skills:String){
    fun matches(candidate:List<FlowNode>,agentVersions:Map<String,String>,skillVersion:String)=
        graph==contentId(flowText(candidate).toByteArray()) && agents==agentVersions && skills==skillVersion
}
internal fun workflowTriggerObserved(trigger:WorkflowTriggerDraft,elapsedMs:Long,originalSource:String?,currentSource:String?):Boolean{
    require(elapsedMs>=0)
    return when(trigger.kind){
        LocalWorkflowTrigger.TIMER->elapsedMs>=trigger.seconds*1000L
        LocalWorkflowTrigger.SOURCE_CHANGE->elapsedMs<=trigger.seconds*1000L && originalSource!=null && currentSource!=null && currentSource!=originalSource
        else->false
    }
}
internal fun triggeredWorkflowNodes(nodes:List<FlowNode>)=validateWorkflow(nodes).map{it.copy(confirm=true)}
