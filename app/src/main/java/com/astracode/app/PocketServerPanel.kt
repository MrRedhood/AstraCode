package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import com.astracode.app.storage.WorkspaceSafety
import kotlinx.coroutines.*

@Composable
internal fun Bench.offlineServerPage(){
    val scope=rememberCoroutineScope()
    var mode by remember(run.workspace){mutableStateOf("Local services")}
    Row(Modifier.horizontalScroll(rememberScrollState())){
        FilterChip(mode=="Local services",{mode="Local services"},{Text("Local services")},modifier=Modifier.testTag("pocket-local-service-mode"),enabled=idle)
        FilterChip(mode=="Node / Python",{mode="Node / Python"},{Text("Node / Python")},modifier=Modifier.testTag("pocket-runtime-mode"),enabled=idle)
    }
    if(mode=="Node / Python"){
        Column(Modifier.testTag("pocket-runtime-content")){ pocketRuntimePage() }
        return
    }
    var kinds by remember(run.workspace){mutableStateOf(setOf(PocketServiceKind.MOCK))}
    var mocks by remember(run.workspace){mutableStateOf(listOf(PocketMock("GET","/health",200,"{\"ok\":true}")))}
    var mockVerb by remember(run.workspace){mutableStateOf("GET")}
    var mockPath by remember(run.workspace){mutableStateOf("/items")}
    var mockStatus by remember(run.workspace){mutableStateOf("200")}
    var mockBody by remember(run.workspace){mutableStateOf("[]")}
    var sources by remember(run.workspace){mutableStateOf("index.html")}
    var upstream by remember(run.workspace){mutableStateOf("")}
    var latency by remember(run.workspace){mutableStateOf("0")}
    var failure by remember(run.workspace){mutableStateOf(PocketFailure.NONE)}
    var endpoints by remember(run.workspace){mutableStateOf(emptyMap<PocketServiceKind,String>())}
    var runningSuite by remember(run.workspace){mutableStateOf<PocketServiceSuite?>(null)}
    DisposableEffect(run.workspace){onDispose{runningSuite?.close()}}
    SectionHeading("Pocket local development services")
    Note("Private IPv4 loopback only. One short-lived random session URL per service; keep it private. Select services to start as a group, with mock upstream before dependent gateway. Only explicit selected static text snapshots are exposed. No external requests, no LAN, no deployment. A trusted browser can execute selected HTML scripts, which can make its own network requests; inspect them before opening.")
    val names=mapOf(PocketServiceKind.WEB to "Static HTTP website",PocketServiceKind.MOCK to "Mock JSON API",
        PocketServiceKind.OBJECTS to "In-memory object storage",PocketServiceKind.WEBSOCKET to "WebSocket echo / broadcast room",
        PocketServiceKind.GATEWAY to "Loopback reverse proxy",PocketServiceKind.SQLITE to "In-memory SQLite fixture API")
    PocketServiceKind.entries.forEach{kind->
        Row(verticalAlignment=Alignment.CenterVertically){
            Checkbox(kind in kinds,{on->kinds=if(on)kinds+kind else kinds-kind},enabled=idle)
            Text(names.getValue(kind))
        }
    }
    if(PocketServiceKind.WEB in kinds){
        OutlinedTextField(sources,{sources=it.take(3800)},label={Text("Exact project HTML/CSS/JS/JSON/text paths, one per line")},modifier=Modifier.fillMaxWidth(),maxLines=5,enabled=idle)
        Note("Root URL serves index.html. Relative assets must be selected too. Not a live filesystem server.")
    }
    if(PocketServiceKind.MOCK in kinds){
        SectionHeading("Mock responses")
        mocks.forEach{m->Row(verticalAlignment=Alignment.CenterVertically){
            Text(m.method+" "+m.path+" → "+m.status,Modifier.weight(1f))
            TextButton({mocks=mocks-m},enabled=idle){Text("Remove")}
        };Note(m.body.take(160))}
        choices(listOf("GET","POST","PUT","DELETE"),mockVerb){mockVerb=it}
        OutlinedTextField(mockPath,{mockPath=it.take(250)},label={Text("Route path")},enabled=idle)
        OutlinedTextField(mockStatus,{mockStatus=it.take(3).filter(Char::isDigit)},label={Text("Response status")},enabled=idle)
        OutlinedTextField(mockBody,{mockBody=it.take(16000)},label={Text("JSON response (test data only)")},modifier=Modifier.fillMaxWidth(),enabled=idle)
        button("Add mock response",mocks.size<20){
            val candidate=PocketMock(mockVerb,mockPath,mockStatus.toIntOrNull()?:0,mockBody)
            if(runCatching{PocketServiceConfig(setOf(PocketServiceKind.MOCK),mocks=mocks+candidate);require(cleaned(candidate.body)==candidate.body)}.isSuccess)mocks=mocks+candidate
            else report="Check unique method/path, HTTP status and bounded JSON; remove credentials."
        }
    }
    if(PocketServiceKind.GATEWAY in kinds){
        OutlinedTextField(upstream,{upstream=it.take(5).filter(Char::isDigit)},label={Text("Optional existing loopback port (default: selected mock)")},enabled=idle)
        Note("Only exact 127.0.0.1 and reviewed port. No redirect, credential/cookie/header forwarding, arbitrary URL or chunked upstream. Proxy request methods may modify the trusted local test service; choose it carefully.")
    }
    if(PocketServiceKind.MOCK in kinds||PocketServiceKind.GATEWAY in kinds){
        SectionHeading("Network conditions for mock / proxy")
        OutlinedTextField(latency,{latency=it.take(4).filter(Char::isDigit)},label={Text("Added response latency (0–2000 ms)")},enabled=idle)
        choices(PocketFailure.entries.map{it.name},failure.name){failure=PocketFailure.valueOf(it)}
        Note("UNAVAILABLE returns HTTP 503. TIMEOUT withholds a response for four seconds then closes. Both enabled mock and proxy apply settings separately.")
    }
    if(PocketServiceKind.OBJECTS in kinds)Note("Object storage: GET /objects lists keys; PUT, GET, DELETE /objects/name; at most 20 session objects, 512 KiB total. Not cloud/S3-compatible storage.")
    if(PocketServiceKind.SQLITE in kinds)Note("Fixture DB: GET /rows, POST /rows with JSON {\"label\":\"test\"}, DELETE /rows/id. Up to 100 rows; private temporary in-memory SQLite, erased when stopped.")
    if(PocketServiceKind.WEBSOCKET in kinds)Note("Text echo path /echo, or replace /echo with /room for up to four local clients broadcasting text to peers. Supports masked text frames, ping/pong and close; bounded lifetime. No LAN.")
    button("Review and start local services",kinds.isNotEmpty()){
        val selected=kinds.toSet();val exactMocks=mocks.toList();val exactSources=sources.lines().map{it.trim()}.filter{it.isNotEmpty()}
        val portText=upstream;val delayText=latency;val exactFailure=failure
        run.launchSystem(scope,"Start reviewed Pocket local services",AstraSystem.RUNTIME){
            val port=if(portText.isBlank())null else requireNotNull(portText.toIntOrNull())
            val ms=requireNotNull(delayText.toIntOrNull())
            require(!dirty())
            val files=if(PocketServiceKind.WEB in selected){
                require(ChatTool.READ in enabled());require(exactSources.size in 1..30&&exactSources.distinct().size==exactSources.size)
                withContext(Dispatchers.IO){exactSources.associateWith{path->
                    WorkspaceSafety.validatePath(path);require(!WorkspaceSafety.isReservedPath(path))
                    val value=requireNotNull(projectText(storage,path)){"Selected saved file unavailable."}
                    require(cleaned(value)==value){"Remove likely credentials from selected static file."}
                    value
                }}
            }else emptyMap()
            val conf=PocketServiceConfig(selected,files,if(PocketServiceKind.MOCK in selected)exactMocks else emptyList(),port,ms,exactFailure)
            val summary=buildString{
                appendLine(selected.joinToString{names.getValue(it)})
                appendLine("IPv4 loopback only, 3 minutes or 64 connections per listener. No automatic resume.")
                if(files.isNotEmpty())appendLine(files.entries.joinToString("\n"){it.key+" · "+it.value.toByteArray().size+" bytes · SHA "+contentId(it.value.toByteArray())})
                exactMocks.takeIf{PocketServiceKind.MOCK in selected}?.forEach{appendLine(it.method+" "+it.path+" → "+it.status+" · "+it.body)}
                if(port!=null)appendLine("Exact loopback proxy destination: 127.0.0.1:"+port+" · client requests may change test data.")
                appendLine("Simulated delay: "+ms+" ms; failure: "+exactFailure.name)
            }
            check(gate.review("Start reviewed local services?",summary,"Start private services"))
            require(PocketServiceKind.WEB !in selected || ChatTool.READ in enabled())
            var db:PocketSqliteStore?=null;var suite:PocketServiceSuite?=null
            try{
                if(PocketServiceKind.SQLITE in selected)withContext(Dispatchers.IO){db=PocketSqliteStore()}
                val handler=db?.let{store->{request:PocketRequest->store.respond(request)}}
                withContext(Dispatchers.IO){suite=PocketServiceSuite(conf,handler)}
                val live=requireNotNull(suite);runningSuite=live;endpoints=live.endpoints
                val until=System.nanoTime()+180_000_000_000L
                while(live.active&&System.nanoTime()<until){
                    delay(200)
                    require(PocketServiceKind.WEB !in selected || ChatTool.READ in enabled()){"Read permission changed. Services stopped."}
                }
                report="Bounded local services ended; object and SQLite session data discarded."
            } finally{
                endpoints=emptyMap();runningSuite=null
                suite?.close();db?.close()
            }
        }
    }
    if(endpoints.isNotEmpty()){
        Text("Private session URLs (secret)",style=MaterialTheme.typography.titleMedium)
        endpoints.forEach{(kind,url)->Text(names.getValue(kind));SelectionContainer{Text(url)}}
        TextButton(run::cancel){Text("Stop all local services")}
    }
}

@Composable
private fun Bench.pocketRuntimePage(){
    val scope=rememberCoroutineScope()
    var kind by remember(run.workspace){mutableStateOf(PocketRuntimeKind.NODE)}
    var path by remember(run.workspace){mutableStateOf("astra-local-server.js")}
    var port by remember(run.workspace){mutableStateOf("8765")}
    var custom by remember(run.workspace){mutableStateOf(false)}
    var status by remember(run.workspace){mutableStateOf("")}
    SectionHeading("Local Node.js and Python runtime servers")
    Note("Use an already-installed compatible Node.js or Python runtime. Run a generated standard-library fixture, or explicitly authorize a trusted existing exported Node HTTP handler/Express app or Python WSGI application (e.g. Flask) with a loopback adapter. No dependency downloads. Adapter binds 127.0.0.1 and uses a private session URL; imported code and its dependencies are not sandboxed and may open other sockets or make their own network requests.")
    choices(listOf("Generated fixture","Trusted existing backend"),if(custom)"Trusted existing backend" else  "Generated fixture"){
        custom=it=="Trusted existing backend";path=(if(custom)"app." else  "astra-local-server.")+kind.suffix
    }
    choices(PocketRuntimeKind.entries.map{it.name},kind.name){
        kind=PocketRuntimeKind.valueOf(it);path=(if(custom)"app." else  "astra-local-server.")+kind.suffix
    }
    OutlinedTextField(path,{path=it.take(160)},label={Text(if(custom)"Saved trusted backend entry file" else  "New saved runtime source path")},enabled=idle)
    OutlinedTextField(port,{port=it.filter(Char::isDigit).take(5)},label={Text("Local port")},enabled=idle)
    if(custom)Note("Node entry must export default or named handler compatible with (req,res). Python entry must expose app WSGI callable. Trusted code can access local project resources and external services; inspect source and dependencies before approval. Session prefix is stripped for handler routing; absolute redirects/assets may require adaptation.")
    else task("Create reviewed runtime starter",path.endsWith("."+kind.suffix)){
        val exact=path;val selected=kind;val starter=pocketRuntimeStarter(selected)
        pocketRuntimeCommand(selected,exact,port.toIntOrNull()?:0)
        check(gate.review("Create local runtime source?",exact+"\n"+starter,"Create starter"))
        makeFiles(mapOf(exact to starter))
        "Created loopback standard-library server. No packages installed."
    }
    button("Review and run saved runtime server",path.isNotBlank()){
        val exactPath=path;val selected=kind;val exactPort=port.toIntOrNull()?:0;val existing=custom
        run.launchSystem(scope,"Run reviewed local runtime server",AstraSystem.RUNTIME){
            require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled()&&!dirty())
            WorkspaceSafety.validatePath(exactPath);require(!WorkspaceSafety.isReservedPath(exactPath))
            val source=requireNotNull(projectText(storage,exactPath)){"Saved safe source not available."}
            val starter=pocketRuntimeStarter(selected)
            if(!existing)require(source==starter){"Starter changed or missing. Select trusted existing backend after review."}
            val plan=if(existing)PocketBackendPlan(selected,exactPath,exactPort,pocketToken())else null
            val commandText=if(plan!=null)pocketBackendCommand(plan)else pocketRuntimeCommand(selected,exactPath,exactPort)
            val warning=if(existing)"\nThe selected trusted code and dependencies execute as ordinary local runtime code, not a sandbox. Only the adapter controls its own loopback listener. No public bind or download by the adapter. Incoming session requests can change your backend's data." else  "\nGenerated fixture serves only fixed test data."
            check(gate.review("Run exact saved server?",
                exactPath+"\nSHA "+contentId(source.toByteArray())+"\n127.0.0.1:"+exactPort+"\n"+(if(existing)pocketBackendAdapter(selected)else commandText)+warning+"\nStop manually or after five minutes.","Run server"))
            require(projectText(storage,exactPath)==source){"Source changed after review."}
            check(withContext(Dispatchers.IO){pocketPortAvailable(exactPort)}){"Port is occupied or unavailable."}
            status="Starting approved local process…"
            try{
                coroutineScope{
                    val runtime=async{command(commandText,privateOutput=true)}
                    val deadline=System.nanoTime()+10_000_000_000L
                    var observed=false
                    while(!runtime.isCompleted&&System.nanoTime()<deadline){
                        delay(400)
                        if(withContext(Dispatchers.IO){pocketRuntimeHealthy(exactPort,if(selected==PocketRuntimeKind.NODE)"node" else  "python",plan?.healthPath?:"/health")}){
                            observed=true
                            status=if(plan!=null)"Observed healthy private backend. Keep URL secret: "+plan.endpoint else "Observed healthy local endpoint: http://127.0.0.1:"+exactPort+"/health"
                            break
                        }
                    }
                    if(!observed && !runtime.isCompleted)status="No matching loopback health response yet. Stop and inspect runtime if needed."
                    val result=runtime.await()
                    report=if(result.ok)"Local runtime command ended." else "Local runtime command stopped or failed; check compatible installed runtime and timeout."
                }
            }finally{status=""}
        }
    }
    if(status.isNotBlank()){SelectionContainer{Text(status)};TextButton(run::cancel){Text("Stop runtime server")}}
}
