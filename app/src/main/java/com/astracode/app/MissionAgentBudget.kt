package com.astracode.app

import org.json.JSONObject
import kotlin.coroutines.CoroutineContext

internal data class AgentBudgetConfig(val requests:Int,val tokens:Long,val seconds:Int,val estimatedCostMicros:Long,val commands:Int=6){
    init{require(requests in 1..8 && tokens in 4000..200000 && seconds in 15..300 && estimatedCostMicros in 0..100_000_000 && commands in 1..24)}
    fun identity()="$requests:$tokens:$seconds:$estimatedCostMicros:$commands"
    companion object{
        fun from(settings:Map<String,String>):AgentBudgetConfig?{
            if(settings["agentBudget"]!="on")return null
            return AgentBudgetConfig(settings["agentBudgetRequests"]?.toIntOrNull() ?:2,settings["agentBudgetTokens"]?.toLongOrNull() ?:32000,
                settings["agentBudgetSeconds"]?.toIntOrNull() ?:120,settings["agentBudgetCostMicros"]?.toLongOrNull() ?:0L,settings["agentBudgetCommands"]?.toIntOrNull() ?:6)
        }
    }
}
internal data class AgentBudgetUse(val requests:Int=0,val tokens:Long=0,val costMicros:Long=0){
    init{require(requests in 0..8 && tokens in 0..200000 && costMicros in 0..100_000_000)}
}
internal data class MissionAgentBudgetLedger(val key:String,val config:AgentBudgetConfig,val agents:Map<String,AgentBudgetUse> = emptyMap()){
    init{
        require(key.matches(Regex("[a-f0-9]{64}")) && agents.size<=32 && agents.keys.all{it.matches(Regex("[a-z0-9:-]{1,60}"))})
        require(agents.values.all{it.requests<=config.requests && it.tokens<=config.tokens})
        if(config.estimatedCostMicros>0)require(agents.values.sumOf{it.costMicros}<=config.estimatedCostMicros)
    }
    fun reserve(agent:String,inputEnvelope:Long,maxOutput:Int,costMicros:Long?):MissionAgentBudgetLedger{
        require(inputEnvelope>=1 && maxOutput in 1..12000)
        require(config.estimatedCostMicros==0L || costMicros!=null){"Known model price metadata required for spending estimate limit."}
        val prior=agents[agent] ?:AgentBudgetUse()
        val tokens=prior.tokens+inputEnvelope+maxOutput
        val cost=prior.costMicros+(if(config.estimatedCostMicros>0)requireNotNull(costMicros) else 0L)
        require(prior.requests<config.requests && tokens<=config.tokens){"Agent request/token envelope exhausted."}
        require(config.estimatedCostMicros==0L || agents.values.sumOf{it.costMicros}-prior.costMicros+cost<=config.estimatedCostMicros){"Estimated mission spending limit reached."}
        return copy(agents=agents+(agent to AgentBudgetUse(prior.requests+1,tokens,cost)))
    }
    fun encode():Map<String,String> = mapOf("key" to key,"config" to config.identity(),"uses" to JSONObject(agents.mapValues{(_,u)->
        JSONObject().put("requests",u.requests).put("tokens",u.tokens).put("costMicros",u.costMicros)
    }).toString())
    companion object{
        fun restore(key:String,config:AgentBudgetConfig,record:Map<String,String>):MissionAgentBudgetLedger{
            require(record["key"]==key && record["config"]==config.identity()){"Budget receipt missing or changed; cannot resume without new approval."}
            val use=JSONObject(record.getValue("uses"))
            return MissionAgentBudgetLedger(key,config,use.keys().asSequence().associateWith{k->val v=use.getJSONObject(k);AgentBudgetUse(v.getInt("requests"),v.getLong("tokens"),v.getLong("costMicros"))})
        }
    }
}
internal class MissionBudgetAgent(val id:String):CoroutineContext.Element{
    companion object Key:CoroutineContext.Key<MissionBudgetAgent>
    override val key:CoroutineContext.Key<*> get()=Key
}
internal fun estimatedMicros(cost:Double?):Long?=cost?.takeIf{it.isFinite() && it>=0 && it<=1000}?.let{kotlin.math.ceil(it*1_000_000.0).toLong()}
internal const val missionAgentBudgetSlot="mission-agent-resource-budget"
