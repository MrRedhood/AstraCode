package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun Bench.webhookEnginePage() {
    var repo by remember(run.workspace){mutableStateOf("")}
    var branch by remember(run.workspace){mutableStateOf("main")}
    var event by remember(run.workspace){mutableStateOf("push")}
    var port by remember(run.workspace){mutableStateOf("8765")}
    var secret by remember(run.workspace){mutableStateOf("")}
    var reveal by remember(run.workspace){mutableStateOf(false)}
    var chosen by remember(run.workspace){mutableStateOf("")}
    var listening by remember(run.workspace){mutableStateOf("")}
    var latest by remember(run.workspace){mutableStateOf("")}
    val templates=cfg.filterKeys{it.startsWith("flow.")}.mapKeys{it.key.removePrefix("flow.")}
    SectionHeading("Authenticated webhook workflow trigger")
    Note("One foreground GitHub webhook trigger at a time. Receiver binds only to 127.0.0.1; use a separately authorized trusted local relay/HTTPS tunnel that preserves raw JSON, signature headers and rewrites Host to loopback. AstraCode does not create a public tunnel or GitHub webhook. Signed exact repository/branch push or completed failed workflow run can trigger review of one saved agent workflow; raw event content never enters tool/model prompt. Each step requires fresh approval.")
    OutlinedTextField(repo,{repo=it.take(160)},label={Text("Exact owner/repository")},singleLine=true,enabled=idle)
    OutlinedTextField(branch,{branch=it.take(160)},label={Text("Exact branch")},singleLine=true,enabled=idle)
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
        FilterChip(event=="push",{event="push"},{Text("Push")},enabled=idle)
        FilterChip(event=="workflow_run",{event="workflow_run"},{Text("CI failure")},enabled=idle)
    }
    OutlinedTextField(port,{port=it.filter(Char::isDigit).take(5)},label={Text("Private loopback port")},singleLine=true,enabled=idle)
    OutlinedTextField(secret,{secret=it.take(64)},label={Text("Generated 64-hex GitHub webhook secret")},singleLine=true,
        visualTransformation=PasswordVisualTransformation(),enabled=idle)
    Row {
        TextButton({secret=newWebhookSecret();reveal=true},enabled=idle){Text("Generate private secret")}
        TextButton({reveal=!reveal},enabled=secret.isNotBlank()){Text(if(reveal)"Hide secret" else "Show secret")}
    }
    if(reveal && secret.isNotBlank())SelectionContainer{Text(secret)}
    if(templates.isEmpty())Note("Save an agent workflow in the Workflow tab first.")
    else choices(templates.keys.sorted(),chosen){chosen=it}
    Button({
        val rule=runCatching{WebhookRule(repo,branch,event)}.getOrNull()
        val exactSecret=secret;reveal=false
        val exactPort=port.toIntOrNull() ?:return@Button
        val templateName=chosen;val definition=templates[templateName] ?:return@Button
        run.launch(owner,"Listen for one authenticated webhook") {
            require(ChatTool.WEB in enabled())
            val exactRule=requireNotNull(rule){"Invalid repository or branch."}
            val flow=parseFlow(definition);require(flow.isNotEmpty())
            val agentVersions=flow.filterNot{it.apiSequence}.map{it.agent}.distinct().associateWith{agent->
                val recipe=requireNotNull(shelf.library.agents.singleOrNull{it.name==agent}){"Saved agent missing."}
                contentId(recipe.packageText().toByteArray())
            }
            val skills=strategySkillsFingerprint(shelf.skills.map{it.id to it.skill.orEmpty()})
            val digest=contentId(definition.toByteArray())
            check(gate.review("Listen for matching signed GitHub event?",
                exactRule.repository+" · "+exactRule.branch+" · "+exactRule.event+"\nLocal port "+exactPort+
                    "\nSaved workflow "+templateName+" · SHA "+digest+"\nOne authenticated delivery, 5-minute limit, persistent replay protection. No public listener; separate approval before workflow, no event payload instructions used.","Start loopback receiver"))
            var receiver:WebhookLoopbackServer?=null
            val received=try {
                withContext(Dispatchers.IO){receiver=WebhookLoopbackServer(exactPort,exactRule,exactSecret)}
                val server=requireNotNull(receiver)
                listening=server.address
                val lockedRecords=records
                cancellableTransfer(server){ensure->server.receive(300,{ensure();check(ChatTool.WEB in run.enabled()){"Web scope revoked."}}){accepted->
                    val replay=lockedRecords.read("webhook-replay")
                    val (bodyKey,deliveryKey)=webhookReplayKeys(exactSecret,accepted)
                    if(bodyKey in replay || deliveryKey in replay)return@receive false
                    require(replay.size<=998){"Replay ledger full. Rotate old secrets before clearing."}
                    lockedRecords.save("webhook-replay",replay+mapOf(bodyKey to accepted.summary(),deliveryKey to "accepted"))
                    lockedRecords.save("webhook-last",mapOf("event" to accepted.summary(),"workflow" to templateName,"digest" to digest,"phase" to "accepted"))
                    true
                }}
            }finally{listening="";receiver?.close()}
            latest=received.summary()
            check(benchSettings["flow."+templateName]==definition){"Workflow changed since listener start; event recorded, no execution."}
            require(agentVersions.all{(agent,version)->shelf.library.agents.singleOrNull{it.name==agent}?.packageText()?.let{contentId(it.toByteArray())}==version}
                && strategySkillsFingerprint(shelf.skills.map{it.id to it.skill.orEmpty()})==skills){"Agent or selected skill revision changed; no workflow executed."}
            if(!gate.review("Run saved workflow for verified event?",
                latest+"\nWorkflow "+templateName+"\nExact saved steps:\n"+flow.joinToString("\n"){it.agent+" · "+it.argument}+
                    "\nEvery step requires fresh approval. External event body is not passed to agents.","Review workflow steps")) {
                withContext(Dispatchers.IO){records.save("webhook-last",mapOf("event" to latest,"workflow" to templateName,"digest" to digest,"phase" to "declined"))}
                return@launch
            }
            withContext(Dispatchers.IO){records.save("webhook-last",mapOf("event" to latest,"workflow" to templateName,"digest" to digest,"phase" to "running"))}
            val outcome=try {executeFlow(flow.map{it.copy(confirm=true)},false)}
            catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){
                withContext(Dispatchers.IO){records.save("webhook-last",mapOf("event" to latest,"workflow" to templateName,"digest" to digest,"phase" to "failed / review"))}
                throw error
            }
            withContext(Dispatchers.IO){records.save("webhook-last",mapOf("event" to latest,"workflow" to templateName,"digest" to digest,"phase" to "workflow returned"))}
            report=outcome.take(12000)
        }
    },enabled=idle && repo.isNotBlank() && branch.isNotBlank() && chosen in templates && secret.matches(Regex("[a-f0-9]{64}")) && (port.toIntOrNull() ?:0) in 1024..65535){Text("Review and listen for one event")}
    if(listening.isNotBlank()) {
        Note("Listening: "+listening+" · Keep your trusted relay configured. Matching delivery is authenticated before acceptance.")
        TextButton(run::cancel){Text("Stop listener")}
    }
    if(latest.isNotBlank())Note("Last accepted: "+latest)
    TextButton({
        actionFor(AstraSystem.BRIDGE,"Read latest webhook receipt"){
            val map=withContext(Dispatchers.IO){records.read("webhook-last")}
            if(map.isEmpty())"No webhook receipt." else map.entries.joinToString("\n"){it.key+": "+it.value}
        }
    },enabled=idle){Text("Latest event receipt")}
    TextButton({
        actionFor(AstraSystem.BRIDGE,"Clear replay ledger after rotating secrets"){
            check(gate.review("Clear persistent webhook replay protection?","Only after invalidating all previously used webhook secrets at the sender. Clearing with an old secret may permit captured deliveries to be replayed. No workflow executed.","Clear after rotation"))
            withContext(Dispatchers.IO){records.save("webhook-replay",emptyMap())}
            secret="";reveal=false;"Replay ledger cleared; generate a new private secret."
        }
    },enabled=idle){Text("Reset after rotating old secrets")}
}
