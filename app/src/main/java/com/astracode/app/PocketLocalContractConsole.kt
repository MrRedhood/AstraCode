package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.astracode.connectors.AstraOfflineNetwork
import kotlinx.coroutines.*

/** Manual local client while a suite remains active; it never accepts an arbitrary host or public URL. */
@Composable
internal fun PocketLocalContractConsole(run:DevelopmentRun,suite:PocketServiceSuite){
    val scope=rememberCoroutineScope()
    val kinds=suite.endpoints.keys.filter{it!=PocketServiceKind.WEBSOCKET}
    if(kinds.isEmpty())return
    var kind by remember(suite){mutableStateOf(kinds.first())}
    var method by remember(suite){mutableStateOf("GET")}
    var path by remember(suite){mutableStateOf("/health")}
    var body by remember(suite){mutableStateOf("")}
    var contentType by remember(suite){mutableStateOf("application/json")}
    var contractMode by remember(suite){mutableStateOf(false)}
    var schemaPath by remember(suite){mutableStateOf("openapi.json")}
    var template by remember(suite){mutableStateOf("/health")}
    var expected by remember(suite){mutableStateOf("200")}
    var busy by remember(suite){mutableStateOf(false)}
    var result by remember(suite){mutableStateOf("")}
    SectionHeading("Live local service console")
    Note("While this private suite is running, send a reviewed request directly to one of its own numeric loopback listeners. No arbitrary URL, public network or AI. Optional OpenAPI JSON contract runs the existing verifier against the actually observed local response and records only bounded evidence. Available with AstraOffline enabled. A configured local proxy or user backend can execute its own trusted code; review mutation requests.")
    if(AstraOfflineNetwork.enabled)Note("AstraOffline enabled · local-only client")
    Row(Modifier.horizontalScroll(rememberScrollState())){
        kinds.forEach{k->FilterChip(kind==k,{kind=k},{Text(k.name)},enabled=!busy)}
    }
    Row(Modifier.horizontalScroll(rememberScrollState())){
        listOf("GET","POST","PUT","DELETE").forEach{verb->FilterChip(method==verb,{method=verb},{Text(verb)},enabled=!busy)}
    }
    OutlinedTextField(path,{path=it.take(512)},label={Text("Exact local route (relative /path)")},modifier=Modifier.fillMaxWidth(),enabled=!busy)
    if(method in setOf("POST","PUT")){
        Row(Modifier.horizontalScroll(rememberScrollState())){
            listOf("application/json","text/plain").forEach{type->FilterChip(contentType==type,{contentType=type},{Text(type)},enabled=!busy&&!contractMode)}
        }
        OutlinedTextField(body,{body=it.take(16000)},label={Text("Local test request body")},modifier=Modifier.fillMaxWidth(),maxLines=5,enabled=!busy)
    }
    FilterChip(contractMode,{contractMode=!contractMode;if(contractMode)contentType="application/json"},{Text("Verify actual OpenAPI response")},enabled=!busy)
    if(contractMode){
        OutlinedTextField(schemaPath,{schemaPath=it.take(240)},label={Text("Saved JSON OpenAPI 3.0 specification")},enabled=!busy)
        OutlinedTextField(template,{template=it.take(512)},label={Text("Documented path template")},enabled=!busy)
        OutlinedTextField(expected,{expected=it.take(3).filter(Char::isDigit)},label={Text("Expected HTTP status")},enabled=!busy)
    }
    OutlinedButton({
        val selected=kind;val verb=method;val route=path;val payload=body.takeIf{verb in setOf("POST","PUT")&&!it.isBlank()}
        val type=contentType;val verify=contractMode;val specPath=schemaPath;val documented=template;val status=expected.toIntOrNull()
        busy=true;result=""
        scope.launch{
            try{
                require(suite.active);pocketPath(route);require(payload==null||cleaned(payload)==payload)
                val spec=if(verify){
                    require(ChatTool.READ in run.enabled())
                    require(matchesApiContractPath(documented,route)&&status!=null&&status in 100..599)
                    withContext(Dispatchers.IO){requireNotNull(projectText(run.storage,specPath)){"Saved safe specification unavailable."}}
                }else null
                val details=selected.name+" · "+verb+" "+route+"\nThis exact running session only. "+(if(payload!=null)"Body:\n"+payload else "No body")+
                    (if(spec!=null)"\nSchema SHA "+contentId(spec.toByteArray())+" · expected "+status else "")+
                    "\nMutation methods can change the selected local test service. No public destination."
                check(run.gate.review("Send exact local test request?",details,"Send local request"))
                require(suite.active)
                if(spec!=null){
                    require(ChatTool.READ in run.enabled()&&withContext(Dispatchers.IO){projectText(run.storage,specPath)}==spec){"Specification or read permission changed."}
                    val observed=withContext(Dispatchers.IO){pocketLocalContract(suite,selected,spec,documented,verb,route,requireNotNull(status),payload)}
                    val summary=buildString{
                        appendLine(if(observed.evidence.passed) "PASS · live local JSON contract" else "FAIL · live local JSON contract")
                        appendLine(selected.name+" · "+verb+" "+documented+" · expected "+status+" · observed "+(observed.status?.toString()?:"request rejected before send"))
                        appendLine("Schema SHA-256 "+observed.schemaDigest+" · elapsed "+observed.elapsedMillis+" ms")
                        observed.evidence.errors.forEach{appendLine(cleaned(it).take(500))}
                    }.take(16000)
                    withContext(Dispatchers.IO){run.records.save("api-contract-evidence",mapOf("at" to System.currentTimeMillis().toString(),"result" to summary))}
                    result=summary
                }else{
                    val start=System.nanoTime()
                    val reply=withContext(Dispatchers.IO){suite.localRequest(selected,verb,route,payload?.toByteArray()?:byteArrayOf(),type)}
                    val preview=if(reply.type.startsWith("application/json")||reply.type.startsWith("text/plain"))
                        runCatching{cleaned(reply.body.toString(Charsets.UTF_8)).take(4096)}.getOrDefault("[not text]")
                        else "[binary response; no inline rendering]"
                    result="HTTP "+reply.status+" · "+reply.type+" · "+reply.body.size+" bytes · "+((System.nanoTime()-start)/1_000_000L)+" ms\n"+preview
                }
            }catch(e:CancellationException){throw e}catch(e:Exception){result=cleaned(e.message.orEmpty()).take(500).ifBlank{"Local request did not complete."}}
            finally{busy=false}
        }
    },enabled=!busy&&suite.active){Text(if(busy)"Local request in progress" else "Review and send local request")}
    if(result.isNotBlank())SelectionContainer{Text(result)}
}
