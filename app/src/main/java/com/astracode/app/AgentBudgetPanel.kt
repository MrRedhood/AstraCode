package com.astracode.app

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun Bench.agentBudgetPage(){
    val current=runCatching{AgentBudgetConfig.from(cfg)}.getOrNull()
    var requests by remember(run.workspace){mutableStateOf((current?.requests ?:4).toString())}
    var tokens by remember(run.workspace){mutableStateOf((current?.tokens ?:64000).toString())}
    var commands by remember(run.workspace){mutableStateOf((current?.commands ?:6).toString())}
    var seconds by remember(run.workspace){mutableStateOf((current?.seconds ?:120).toString())}
    var cost by remember(run.workspace){mutableStateOf((current?.estimatedCostMicros ?:0L).let{java.math.BigDecimal.valueOf(it,6).stripTrailingZeros().toPlainString()})}
    SectionHeading("Agent budget controller")
    Note("Optional Mission model and workflow command limits reserve each actual model request before transmission, including retries and independent reviewers. Per-worker/role request and conservative text-token envelope, worker execution deadline, estimated total spending limit. Per-workflow step command/deadline caps supplement existing global model/command/token/time limits. Budget receipts survive interruption; no refund or reset on resume. Cost limit applies to Missions using verified capability routing with known model prices; workflows with metered AI review are blocked while that cap is enabled. Provider billing/tokens can differ. No bypass of quotas. Deadline-capped workers execute serially for safe cancellation.")
    Note(if(current==null)"Optional agent caps off" else "Active configuration: "+current.requests+" requests · "+current.tokens+" reserved text envelope · "+current.seconds+" seconds per worker · estimated cost cap "+if(current.estimatedCostMicros>0)java.math.BigDecimal.valueOf(current.estimatedCostMicros,6).stripTrailingZeros().toPlainString()+" USD" else "off")
    OutlinedTextField(requests,{requests=it.filter(Char::isDigit).take(2)},label={Text("Requests per worker/role (1–8)")},enabled=idle)
    OutlinedTextField(tokens,{tokens=it.filter(Char::isDigit).take(6)},label={Text("Reserved text envelope (4,000–200,000)")},enabled=idle)
    OutlinedTextField(commands,{commands=it.filter(Char::isDigit).take(2)},label={Text("Commands per workflow agent (1–24)")},enabled=idle)
    OutlinedTextField(seconds,{seconds=it.filter(Char::isDigit).take(3)},label={Text("Worker deadline seconds (15–300)")},enabled=idle)
    OutlinedTextField(cost,{cost=it.filter{c->c.isDigit() || c=='.'}.take(11)},label={Text("Estimated total USD (0 = off)")},enabled=idle)
    task("Review and save agent caps"){
        val micros=requireNotNull(cost.toBigDecimalOrNull()).movePointRight(6).longValueExact()
        val exact=AgentBudgetConfig(requireNotNull(requests.toIntOrNull()),requireNotNull(tokens.toLongOrNull()),requireNotNull(seconds.toIntOrNull()),micros,requireNotNull(commands.toIntOrNull()))
        check(gate.review("Set optional Mission agent caps?","Applies to new missions. Existing paused mission identity must remain unchanged to resume. Request and text reservation per role; worker deadline; estimated spend ceiling is not guaranteed merchant billing. No provider request or command now.\n"+exact.identity(),"Save caps"))
        configureBench(mapOf("agentBudget" to "on","agentBudgetRequests" to exact.requests.toString(),"agentBudgetTokens" to exact.tokens.toString(),"agentBudgetSeconds" to exact.seconds.toString(),"agentBudgetCostMicros" to exact.estimatedCostMicros.toString(),"agentBudgetCommands" to exact.commands.toString()))
        "Saved optional Mission agent budget."
    }
    if(current!=null)task("Disable optional agent caps"){
        check(gate.review("Disable caps for new missions?","Existing global request/token/time/command limits remain. A paused mission cannot silently resume under changed caps.","Disable"))
        configureBench(mapOf("agentBudget" to "off"))
        "Optional budget disabled for future missions."
    }
    task("Read last saved reservation receipt"){
        val record=withContext(Dispatchers.IO){records.read(missionAgentBudgetSlot)}
        if(record.isEmpty())"No Mission agent budget receipt." else {
            val config=record.getValue("config").split(':')
            require(config.size==5)
            val ledger=MissionAgentBudgetLedger.restore(record.getValue("key"),AgentBudgetConfig(config[0].toInt(),config[1].toLong(),config[2].toInt(),config[3].toLong(),config[4].toInt()),record)
            buildString{
                appendLine("Last mission reservation receipt (not provider invoice)")
                ledger.agents.toSortedMap().forEach{(agent,use)->appendLine(agent+" · "+use.requests+" requests · "+use.tokens+" text envelope · "+use.costMicros+" estimated micro-USD")}
                appendLine("Estimated reserved total "+ledger.agents.values.sumOf{it.costMicros}/1_000_000.0+" USD")
            }
        }
    }
}
