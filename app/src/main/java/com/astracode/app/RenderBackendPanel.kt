package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*

@Composable
internal fun Bench.renderBackendPage() {
    var service by remember(run.workspace){mutableStateOf("")}
    var token by remember(run.workspace){mutableStateOf("")}
    var commit by remember(run.workspace){mutableStateOf("")}
    var rollback by remember(run.workspace){mutableStateOf("")}
    var snapshot by remember(run.workspace){mutableStateOf<RenderSnapshot?>(null)}
    var record by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var ready by remember(run.workspace){mutableStateOf(false)}
    LaunchedEffect(run.workspace,run.loaded){
        if(run.loaded)try { record=withContext(Dispatchers.IO){run.records.read("render-release")};ready=true }
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){report="Pending Render record unavailable; external deploy actions disabled."}
    }
    SectionHeading("Render backend deployment and rollback")
    Note("Connect an existing authorized Git-backed Render backend. Exact commit deployment and prior deactivated-deploy rollback only, no service creation, plan/billing changes, repo push or environment mutation. Token is session input only. Actions can change a live service; every external action needs a separate exact approval. Provider status is verified through the returned deploy ID and commit.")
    OutlinedTextField(service,{service=it.take(110)},label={Text("Render service ID (srv-…)")},singleLine=true,enabled=idle)
    OutlinedTextField(token,{token=it.take(4096)},label={Text("Render authorization token")},singleLine=true,
        visualTransformation=PasswordVisualTransformation(),enabled=idle)
    Button({
        val id=service;val key=token;token=""
        actionFor(AstraSystem.DEPLOY,"Inspect selected Render backend") {
            require(ChatTool.WEB in enabled())
            check(gate.review("Read selected Render service and recent deployments?",
                "API: api.render.com · "+id+". Token included (hidden). Read service identity and up to 10 deploy records only; no mutation.","Inspect"))
            snapshot=RenderBackendApi(id,key).snapshot();rollback=""
            "Loaded service and recent deploy history."
        }
    },enabled=idle && service.isNotBlank() && token.isNotBlank()){Text("Review and inspect service")}
    val pending=record["phase"] in setOf("intentPending","pending","polling")
    record.takeIf{it.isNotEmpty()}?.let{ saved->
        Note("Last request · "+saved["service"]+" · "+saved["action"]+" · "+saved["phase"]+
            "\nRequested commit "+saved["commit"]+"\nDeploy ID "+saved["deploy"].orEmpty().ifBlank{"not verified"}+
            " · service status "+saved["status"].orEmpty())
        if(saved["deploy"].orEmpty().isNotBlank() && pending) {
            TextButton({
                val key=token;token="";val exact=saved.toMap()
                actionFor(AstraSystem.DEPLOY,"Recheck exact pending Render deployment") {
                    require(ChatTool.WEB in enabled())
                    check(gate.review("Read current exact deploy status?","api.render.com · "+exact["service"]+" / "+exact["deploy"]+". No duplicate deploy or rollback sent.","Check status"))
                    val observed=RenderBackendApi(exact.getValue("service"),key).status(exact.getValue("deploy"))
                    val phase=if(observed.status=="live" && observed.commit==exact["commit"])"verifiedLive" else if(observed.ongoing)"pending" else "finishedNotVerified"
                    val next=exact+mapOf("phase" to phase,"status" to observed.status)
                    withContext(Dispatchers.IO){records.save("render-release",next)};record=next
                    "Render reports "+observed.status+(if(phase=="verifiedLive")" with exact requested commit." else " · not verified live for requested commit.")
                }
            },enabled=idle && token.isNotBlank()){Text("Recheck exact pending deploy")}
        }
        TextButton({
            actionFor(AstraSystem.DEPLOY,"Clear local Render receipt") {
                check(gate.review("Clear local deployment record?","Only local record cleared. If request outcome is uncertain, inspect Render Dashboard first. No remote rollback/cancel or retry.","Clear"))
                withContext(Dispatchers.IO){records.save("render-release",emptyMap())};record=emptyMap()
                "Local record cleared."
            }
        },enabled=idle){Text("Clear record after verification")}
    }
    snapshot?.let{prior->
        Note(prior.service.name+" · "+prior.service.id+" · "+prior.service.type+"\n"+prior.service.repo+" · branch "+prior.service.branch+
            "\nAutomatic deploy setting: "+prior.service.autoDeploy+" (unchanged by this workflow)")
        prior.deployments.forEach { row->
            Note(row.id+" · "+row.status+" · "+(row.commit ?: "commit not reported"))
            if(row.status=="deactivated" && row.commit!=null)FilterChip(rollback==row.id,{rollback=row.id},{Text("Select rollback "+row.id.takeLast(12))},enabled=idle)
        }
        OutlinedTextField(commit,{commit=it.take(40)},label={Text("Already pushed Git commit SHA")},singleLine=true,enabled=idle)
        fun submit(target:RenderDeployment?) {
            val key=token;token=""
            val wanted=target?.commit ?:commit
            val actionName=if(target==null)"Deploy commit" else "Rollback to prior deploy"
            action(actionName) {
                require(ChatTool.WEB in enabled() && ready && !pending)
                require(wanted.matches(Regex("[a-f0-9]{40}")))
                prior.requireStartable()
                if(target!=null)require(prior.live()!=null && target in prior.deployments && target.status=="deactivated")
                check(gate.review("$actionName on live backend?",
                    "api.render.com · "+prior.service.id+" · "+prior.service.name+"\nRepository "+prior.service.repo+
                        "\nCurrent verified live: "+(prior.live()?.id ?: "none observed")+
                        "\nRequested commit "+wanted+(target?.let{"\nExact rollback target "+it.id}?:"")+
                        "\nToken hidden. This can affect live traffic, configuration and database compatibility. Confirm the target version works with current database schema. Auto-deploy is not changed and may later replace this deployment. Verify exact provider status, maximum 12 checks.","Authorize $actionName"))
                var state=mapOf("service" to prior.service.id,"action" to actionName,"commit" to wanted,"phase" to "intentPending")
                if(target!=null)state=state+("rollbackTarget" to target.id)
                suspend fun save(next:Map<String,String>){record=next;withContext(Dispatchers.IO){records.save("render-release",next)}}
                save(state)
                val api=RenderBackendApi(prior.service.id,key)
                val created=if(target==null)api.trigger(prior,wanted) else api.rollback(prior,target)
                state=state+mapOf("deploy" to created.id,"status" to created.status,"phase" to "pending");save(state)
                val last=awaitRenderDeployment(api,created.id,wanted,observe={ observed->
                    state=state+mapOf("status" to observed.status,"phase" to "polling");save(state)
                })
                val phase=if(last.status=="live" && last.commit==wanted)"verifiedLive" else if(last.ongoing)"pending" else "finishedNotVerified"
                state=state+mapOf("phase" to phase,"status" to last.status);save(state)
                if(phase=="verifiedLive")"Render reports exact requested commit live. This is provider deploy status, not independent end-to-end validation."
                else "Render reports "+last.status+". Deployment not verified live; do not retry blindly."
            }
        }
        val canStart=runCatching{prior.requireStartable()}.isSuccess
        OutlinedButton({submit(null)},enabled=idle && ready && !pending && canStart && token.isNotBlank() && commit.matches(Regex("[a-f0-9]{40}"))){Text("Review exact commit deployment")}
        val selected=prior.deployments.singleOrNull{it.id==rollback && it.status=="deactivated" && it.commit!=null}
        OutlinedButton({selected?.let{submit(it)}},enabled=idle && ready && !pending && canStart && prior.live()!=null && token.isNotBlank() && selected!=null){Text("Review exact prior-deploy rollback")}
        if(!canStart)Note("Overlapping deploy, absent verified history or unsupported service state; inspect directly before any external action.")
    }
}
