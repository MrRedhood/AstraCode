package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*

private data class AdvancedExchange(val request:AdvancedNetRequest,val response:AdvancedNetResponse)
@Composable
internal fun Bench.advancedNetworkPanel(){
    val context=LocalContext.current
    val tabs=listOf("HTTP","GraphQL","WebSocket","Collections","Discovery","Ports","Traffic","TLS","OpenAPI")
    var tab by remember(run.workspace){mutableStateOf("HTTP")}
    var host by remember(run.workspace){mutableStateOf("127.0.0.1")}
    var port by remember(run.workspace){mutableStateOf("8080")}
    var scheme by remember(run.workspace){mutableStateOf("http")}
    var routePath by remember(run.workspace){mutableStateOf("/health")}
    var verb by remember(run.workspace){mutableStateOf("GET")}
    var media by remember(run.workspace){mutableStateOf("application/json")}
    var accept by remember(run.workspace){mutableStateOf("*/*")}
    var body by remember(run.workspace){mutableStateOf("")}
    var query by remember(run.workspace){mutableStateOf("query { __typename }")}
    var variables by remember(run.workspace){mutableStateOf("{}")}
    var wsMessage by remember(run.workspace){mutableStateOf("hello")}
    var history by remember(run.workspace){mutableStateOf<List<AdvancedExchange>>(emptyList())}
    var selected by remember(run.workspace){mutableStateOf<AdvancedExchange?>(null)}
    var frames by remember(run.workspace){mutableStateOf<List<AdvancedSocketFrame>>(emptyList())}
    var types by remember(run.workspace){mutableStateOf<List<String>>(emptyList())}
    var fixture by remember(run.workspace){mutableStateOf<PocketServiceSuite?>(null)}
    var fixtureLive by remember(run.workspace){mutableStateOf(false)}
    var requests by remember(run.workspace){mutableStateOf<List<AdvancedSavedRequest>>(emptyList())}
    var name by remember(run.workspace){mutableStateOf("")}
    var baseline by remember(run.workspace){mutableStateOf<AdvancedSavedRequest?>(null)}
    DisposableEffect(run.workspace){onDispose{fixture?.close()}}
    LaunchedEffect(run.workspace){
        requests=withContext(Dispatchers.IO){runCatching{run.records.read("advanced-api-collections").values.map{AdvancedSavedRequest.decode(it)}}.getOrDefault(emptyList())}
        while(true){fixtureLive=fixture?.active==true;delay(500)}
    }
    fun target(protocol:String)=AdvancedNetTarget(protocol,host.trim(),port.toIntOrNull()?:0,routePath)
    fun draft():AdvancedNetRequest=AdvancedNetRequest(target(scheme),verb,
        body.takeIf{verb in setOf("POST","PUT","PATCH")}.orEmpty(),media,accept)
    fun choose(url:String){
        val uri=java.net.URI(url);host=uri.host;port=uri.port.toString()
        routePath=uri.rawPath+(uri.rawQuery?.let{"?"+it}.orEmpty())
        if(uri.scheme=="ws")tab="WebSocket" else{scheme=uri.scheme;tab="HTTP";verb="GET";body=""}
    }
    fun perform(title:String,create:()->AdvancedNetRequest,introspection:Boolean=false){
        action(title){
            val request=create()
            require(cleaned(request.body)==request.body){"Remove likely credentials from the test request."}
            check(gate.review("Send exact reviewed test request?",
                request.method+" "+request.target.url+"\nAccept: "+request.accept+"\nContent-Type: "+request.media+
                (if(request.body.isNotBlank())"\nBody:\n"+request.body else "")+
                "\n"+(if(request.target.loopback)"Exact loopback test listener."else"Exact approved private LAN destination; AstraOffline blocks this.")+
                " No redirects, cookies or public requests. Mutation methods may change the selected test service.","Send request"))
            val response=runInterruptible(Dispatchers.IO){advancedHttp(request)}
            val exchange=AdvancedExchange(request,response)
            selected=exchange;history=(listOf(exchange)+history).take(12)
            if(introspection)types=withContext(Dispatchers.Default){advancedGraphQlTypes(response)}
            "Observed HTTP "+response.status+" · "+response.bytes.size+" bytes · "+response.elapsedMillis+" ms"
        }
    }
    Column(Modifier.fillMaxWidth().glass(radius=10).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Icon(Icons.Outlined.Hub,null,Modifier.size(30.dp),tint=MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)){Text("AstraNetwork",style=MaterialTheme.typography.titleLarge);Note("Local API studio · real request evidence")}
        }
        Note("Only literal 127.0.0.1 or exact private IPv4 LAN destinations. No public network, proxy or redirected connection. Cleartext HTTP/WS is allowed only on loopback; LAN requests use trusted HTTPS. Every request is reviewed; authentication headers are not supported. No TLS verification bypass.")
        if(AstraOfflineNetwork.enabled)Note("AstraOffline enabled · loopback only.")
        if(!fixtureLive)task("Review and launch local test fixtures"){
            check(gate.review("Start bounded local API test fixtures?","Start private loopback mock JSON /health and WebSocket echo. No project files or external network; ends after three minutes or when leaving this station.","Start local fixtures"))
            fixture?.close()
            var started:PocketServiceSuite?=null
            try{
                withContext(Dispatchers.IO){started=PocketServiceSuite(PocketServiceConfig(setOf(PocketServiceKind.MOCK,PocketServiceKind.WEBSOCKET),mocks=listOf(PocketMock("GET","/health",200,"{\"ok\":true}"))))}
                fixture=started
            }catch(error:Throwable){started?.close();throw error}
            fixtureLive=fixture?.active==true
            "Local fixture listeners opened."
        }else{
            Text("● Local fixture listeners active",color=MaterialTheme.colorScheme.primary)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedButton({fixture?.endpoints?.get(PocketServiceKind.MOCK)?.let{choose(it+"health")}},enabled=idle){Text("Use HTTP")}
                OutlinedButton({fixture?.endpoints?.get(PocketServiceKind.WEBSOCKET)?.let(::choose)},enabled=idle){Text("Use socket")}
                TextButton({fixture?.close();fixture=null;fixtureLive=false},enabled=idle){Text("Stop")}
            }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
        tabs.forEach{value->FilterChip(tab==value,{tab=value},{Text(value)},enabled=idle,
            modifier=Modifier.testTag("advanced-network-"+value.lowercase()))}
    }
    when(tab){
        "HTTP","GraphQL","WebSocket"->{
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedTextField(host,{host=it.take(15)},Modifier.weight(2f),label={Text("IPv4 host")},enabled=idle,singleLine=true)
                OutlinedTextField(port,{port=it.filter(Char::isDigit).take(5)},Modifier.weight(1f),label={Text("Port")},enabled=idle,singleLine=true)
            }
            OutlinedTextField(routePath,{routePath=it.take(1300)},Modifier.fillMaxWidth(),label={Text("Relative route /path")},enabled=idle,singleLine=true)
            if(tab!="WebSocket")choices(listOf("http","https"),scheme){scheme=it}
            if(tab=="HTTP"){
                choices(listOf("GET","HEAD","POST","PUT","PATCH","DELETE"),verb){verb=it}
                choices(listOf("*/*","application/json","text/plain"),accept){accept=it}
                if(verb in setOf("POST","PUT","PATCH")){
                    choices(listOf("application/json","text/plain"),media){media=it}
                    OutlinedTextField(body,{body=it.take(16000)},Modifier.fillMaxWidth(),label={Text("Request test body")},enabled=idle,minLines=3,maxLines=6)
                }
                Button({perform("Local HTTP request",::draft)},enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-http-send")){Icon(Icons.Outlined.Send,null);Spacer(Modifier.width(8.dp));Text("Review and send HTTP request")}
            }else if(tab=="GraphQL"){
                OutlinedTextField(query,{query=it.take(8000)},Modifier.fillMaxWidth(),label={Text("GraphQL query")},enabled=idle,minLines=3,maxLines=6)
                OutlinedTextField(variables,{variables=it.take(4000)},Modifier.fillMaxWidth(),label={Text("JSON variables")},enabled=idle,minLines=2,maxLines=4)
                Button({perform("Local GraphQL request",{AdvancedNetRequest(target(scheme),"POST",graphqlPayload(query,variables),"application/json","application/json")})},enabled=idle,modifier=Modifier.fillMaxWidth()){Text("Review and run GraphQL query")}
                OutlinedButton({perform("GraphQL schema introspection",{AdvancedNetRequest(target(scheme),"POST",graphqlPayload(ADVANCED_GRAPH_QUERY,"{}"),"application/json","application/json")},true)},enabled=idle){Text("Review and inspect schema types")}
                types.take(80).forEach{type->Surface(color=MaterialTheme.colorScheme.surfaceContainerHigh,modifier=Modifier.fillMaxWidth()){Text(type,Modifier.padding(6.dp))}}
                if(types.size>80)Note("Additional observed types omitted from visual preview.")
            }else{
                Note("Classic ws on reviewed loopback services only. No extensions, fragmented frames or wss; receives a bounded sample for up to five seconds.")
                OutlinedTextField(wsMessage,{wsMessage=it.take(8000)},Modifier.fillMaxWidth(),label={Text("Optional first text frame")},enabled=idle,maxLines=4)
                task("Review and inspect WebSocket frames"){
                    val exact=target("ws");val message=wsMessage;require(cleaned(message)==message)
                    check(gate.review("Open this exact local WebSocket?",exact.url+"\nMessage:\n"+message+"\nBounded private test session; no redirect, auth headers or automatic reconnect.","Open socket"))
                    frames=runInterruptible(Dispatchers.IO){advancedWebSocket(exact,message)}
                    "Observed "+frames.count{it.direction=="Received"}+" incoming bounded frames; socket closed."
                }
                frames.forEach{frame->
                    Column(Modifier.fillMaxWidth().glass(radius=8).padding(9.dp)){
                        Text((if(frame.direction=="Sent")"↑ "else"↓ ")+frame.direction+" · "+frame.kind+" · "+frame.bytes+" B",
                            color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.titleSmall)
                        if(frame.preview.isNotEmpty())SelectionContainer{Text(frame.preview)}
                    }
                }
            }
            if(tab!="WebSocket")selected?.let{advancedResponseCard(it)}
        }
        "Collections"->{
            SectionHeading("Project request collections & response comparisons")
            Note("Store up to 20 reusable HTTP templates without query strings, session credentials or credential-like bodies. Expected responses store only status and SHA-256 of the exact body, never a full response. Set a reviewed baseline from an observed test.")
            OutlinedTextField(name,{name=it.take(60)},Modifier.fillMaxWidth(),label={Text("Template name")},enabled=idle,singleLine=true)
            task("Save current HTTP draft",name.isNotBlank()){
                val item=AdvancedSavedRequest(name.trim(),draft())
                require(requests.size<20||requests.any{it.name==item.name}){"Collection limit reached."}
                check(gate.review("Save local request template?",item.name+"\n"+item.request.method+" "+item.request.target.url+"\n"+item.request.body+"\nNo credentials or live responses stored.","Save template"))
                val next=(requests.filterNot{it.name==item.name}+item).sortedBy{it.name}
                withContext(Dispatchers.IO){records.save("advanced-api-collections",next.associate{it.name to it.encode()})}
                requests=next;baseline=item
                "Reusable request saved."
            }
            requests.forEach{item->
                Column(Modifier.fillMaxWidth().glass(radius=8).padding(10.dp)){
                    Text(item.name,style=MaterialTheme.typography.titleMedium)
                    Note(item.request.method+" "+item.request.target.url)
                    Note(if(item.expectedStatus!=null)"Expected "+item.expectedStatus+" · body SHA "+item.expectedDigest?.take(12) else "No verified baseline")
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                        TextButton({val r=item.request;host=r.target.host;port=r.target.port.toString();routePath=r.target.path;scheme=r.target.scheme
                            verb=r.method;body=r.body;media=r.media;accept=r.accept;baseline=item;tab="HTTP"},enabled=idle){Text("Load")}
                        TextButton({perform("Run saved local request",{item.request});baseline=item;tab="HTTP"},enabled=idle){Text("Run")}
                        TextButton({action("Remove request template"){
                            check(gate.review("Remove saved request template?",item.name+" and its local expected response digest only.","Remove"))
                            val next=requests.filterNot{it.name==item.name};withContext(Dispatchers.IO){records.save("advanced-api-collections",next.associate{it.name to it.encode()})}
                            requests=next;if(baseline?.name==item.name)baseline=null
                            "Template removed."
                        }},enabled=idle){Text("Remove")}
                    }
                }
            }
            val saved=baseline
            val observed=selected
            if(saved!=null&&observed!=null&&saved.request==observed.request){
                task("Save observed response as expectation"){
                    val replacement=saved.copy(expectedStatus=observed.response.status,expectedDigest=observed.response.digest)
                    check(gate.review("Save observed response expectation?",saved.name+"\nHTTP "+replacement.expectedStatus+"\nExact decoded body SHA-256 "+replacement.expectedDigest+"\nNo response body stored.","Save comparison baseline"))
                    val next=requests.map{if(it.name==saved.name)replacement else it};withContext(Dispatchers.IO){records.save("advanced-api-collections",next.associate{it.name to it.encode()})}
                    requests=next;baseline=replacement
                    "Saved exact observed status and body digest."
                }
                if(saved.expectedStatus!=null)Note(if(saved.matches(observed.response))"MATCH · observed status and body digest match the stored expectation."else"DIFFERS · observed status or exact body changed.")
            }
        }
        "Discovery"->advancedDiscoveryPanel()
        "Ports"->advancedPortsPanel()
        "Traffic"->{
            SectionHeading("This station's observed traffic")
            Note("Only requests explicitly sent here. No interception, packet capture, TLS decryption or observation of other apps. Recent bounded responses stay in memory and clear when leaving.")
            if(history.isEmpty())Note("Send a reviewed HTTP or GraphQL request first.")
            history.forEach{exchange->
                Surface(onClick={selected=exchange},enabled=idle,modifier=Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.medium,
                    color=MaterialTheme.colorScheme.surfaceContainerHigh){
                    Column(Modifier.padding(10.dp)){
                        Text(exchange.request.method+" · "+exchange.request.target.host+":"+exchange.request.target.port)
                        Text("HTTP "+exchange.response.status+" · "+exchange.response.elapsedMillis+" ms · "+exchange.response.bytes.size+" B",
                            color=MaterialTheme.colorScheme.primary)
                    }
                }
            }
            selected?.let{advancedResponseCard(it)}
            TextButton({history=emptyList();selected=null;frames=emptyList();types=emptyList()},enabled=idle){Text("Clear local traffic")}
        }
        "TLS"->advancedCertificatePanel()
        "OpenAPI"->advancedOpenApiPanel()
    }
}
@Composable
private fun advancedResponseCard(exchange:AdvancedExchange){
    val response=exchange.response
    Surface(modifier=Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                Text("HTTP "+response.status,style=MaterialTheme.typography.titleLarge,color=if(response.status in 200..299)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                Text(response.elapsedMillis.toString()+" ms · "+response.bytes.size+" B")
            }
            Note(exchange.request.method+" · "+exchange.request.target.host+":"+exchange.request.target.port)
            response.headers.forEach{(header,value)->Note(header+": "+value)}
            LinearProgressIndicator(progress={ (response.bytes.size.toFloat()/65536).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
            Note("Body size relative to 64 KiB safety limit · SHA "+response.digest.take(16))
            SelectionContainer{Text(response.preview,style=MaterialTheme.typography.bodySmall)}
        }
    }
}
@Composable
private fun Bench.advancedDiscoveryPanel(){
    val context=LocalContext.current
    var type by remember{mutableStateOf("_http._tcp.")}
    var services by remember{mutableStateOf<List<String>>(emptyList())}
    var scanned by remember{mutableStateOf(false)}
    SectionHeading("Authorized LAN service discovery")
    Note("Android DNS-SD/mDNS service-type discovery for four seconds. Service names are untrusted, no resolution or connection is made automatically. Enable only on your own development network; local-network permissions may be required. Disabled in AstraOffline.")
    choices(listOf("_http._tcp.","_https._tcp.","_ssh._tcp.","_adb-tls-connect._tcp."),type){type=it}
    task("Review and discover selected service type",!AstraOfflineNetwork.enabled){
        val selected=type
        check(gate.review("Discover services on your authorized LAN?",selected+"\nDiscover names only, no automatic connection. Android network availability and permissions apply.","Discover LAN services"))
        services=advancedLanDiscovery(context,selected);scanned=true
        "Observed "+services.size+" service names; no connection attempted."
    }
    if(scanned&&services.isEmpty())Note("No service names observed in the discovery window.")
    services.forEach{value->Column(Modifier.fillMaxWidth().glass(radius=8).padding(9.dp)){Text(value);Note("Advertised name only · $type")}}
}
@Composable
private fun Bench.advancedPortsPanel(){
    var ports by remember{mutableStateOf<List<AdvancedManagedPort>>(emptyList())}
    var host by remember{mutableStateOf("127.0.0.1")}
    var port by remember{mutableStateOf("8080")}
    LaunchedEffect(Unit){while(true){ports=AdvancedManagedPorts.snapshot();delay(1000)}}
    SectionHeading("Managed local ports")
    Note("Observed Pocket service and runtime listeners only, not a scan of device apps. Ended sessions are removed automatically.")
    if(ports.isEmpty())Note("No tracked managed listeners.")
    ports.forEach{entry->
        Row(Modifier.fillMaxWidth().glass(radius=8).padding(10.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(Icons.Outlined.Router,null,tint=MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start=10.dp)){Text(entry.label);Note("127.0.0.1:"+entry.port)}
            TextButton({port=entry.port.toString();host="127.0.0.1"},enabled=idle){Text("Select")}
        }
    }
    SectionHeading("Check one exact development port")
    OutlinedTextField(host,{host=it.take(15)},Modifier.fillMaxWidth(),label={Text("IPv4 host")},enabled=idle,singleLine=true)
    OutlinedTextField(port,{port=it.take(5).filter(Char::isDigit)},Modifier.fillMaxWidth(),label={Text("Exact port")},enabled=idle,singleLine=true)
    task("Review and check one port"){
        val target=AdvancedNetTarget("http",host.trim(),port.toIntOrNull()?:0,"/")
        check(gate.review("Check this exact authorized test port?",target.host+":"+target.port+"\nOne bounded TCP connection only; no service probing beyond opening and closing the socket.","Check port"))
        val opened=runInterruptible(Dispatchers.IO){advancedExactPortCheck(target)}
        if(opened)"TCP connection accepted at reviewed address." else "No TCP connection observed; refused, unavailable or timed out."
    }
}
@Composable
private fun Bench.advancedCertificatePanel(){
    var certificateHost by remember{mutableStateOf("127.0.0.1")}
    var recorded by remember(run.workspace){mutableStateOf<List<String>>(emptyList())}
    var picked by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace){recorded=withContext(Dispatchers.IO){runCatching{run.records.read("advanced-dev-certs").keys.sorted()}.getOrDefault(emptyList())}}
    SectionHeading("Local TLS certificates")
    Note("Generate a separate 30-day self-signed development certificate via the compatible installed OpenSSL runtime. Its private key stays in a dedicated local runtime-home directory; never an APK signing key. Self-signed certs are not automatically trusted by AstraCode, Android or other devices; explicitly configure your test service/client.")
    OutlinedTextField(certificateHost,{certificateHost=it.take(15)},label={Text("Optional exact private IPv4 SAN (default loopback)")},modifier=Modifier.fillMaxWidth(),enabled=idle,singleLine=true)
    task("Review and create development TLS certificate",recorded.size<12){
        val id=advancedCertificateId();val script=advancedTlsCreate(id,certificateHost.trim())
        val old=withContext(Dispatchers.IO){records.read("advanced-dev-certs")}
        require(old.size<12)
        check(gate.review("Generate local test key and certificate?", "Creates 30-day self-signed RSA certificate with localhost, loopback and optional exact private IPv4 SAN.\n~/.astracode-dev-certs/"+id+"/cert.pem and key.pem. Private key chmod 600; no network, APK signing or trust changes.","Create development certificate"))
        val result=command(script,privateOutput=true);check(result.ok){"OpenSSL generation or self-verification failed; check the compatible runtime."}
        withContext(Dispatchers.IO){records.save("advanced-dev-certs",old+(id to certificateHost.trim()))}
        recorded=(old.keys+id).sorted();picked=id
        "Created and self-verified development certificate.\n~/.astracode-dev-certs/"+id+"/\n"+result.text.take(2000)
    }
    recorded.forEach{id->FilterChip(picked==id,{picked=id},{Text("Local certificate "+id.take(12))},enabled=idle)}
    if(picked.isNotBlank()){
        Note("Private runtime path: ~/.astracode-dev-certs/"+picked+"/key.pem · never export the private key with this studio.")
        task("Inspect certificate validity and fingerprint"){
            val result=command(advancedTlsInspect(picked),privateOutput=true);check(result.ok){"Certificate missing or not readable."}
            result.text.take(3000)
        }
        task("Review and export public certificate into project"){
            val result=command(advancedTlsInspect(picked,true),privateOutput=true);check(result.ok)
            val pem=withContext(Dispatchers.Default){advancedTlsPublicPem(result.text)}
            val path="dev-certificate-"+picked.take(12)+".crt"
            check(gate.review("Save this public test certificate?",path+"\nSHA "+contentId(pem.toByteArray())+"\nOnly verified public X.509 PEM; no private key.","Save public certificate"))
            makeFiles(mapOf(path to pem))
            "Exported public test certificate to "+path
        }
        task("Review retire managed certificate and key"){
            val exact=picked
            val all=withContext(Dispatchers.IO){records.read("advanced-dev-certs")}
            require(exact in all)
            check(gate.review("Permanently retire this development certificate?", "Removes only its generated private runtime directory ~/.astracode-dev-certs/"+exact+" with cert.pem and key.pem. Stop any test service using it first. Previously exported public certs and every APK signing key remain untouched. This key cannot be restored.","Retire development certificate"))
            val result=command(advancedTlsRemove(exact),privateOutput=true);check(result.ok){"Certificate directory differed or removal was not verified."}
            val next=all-exact;withContext(Dispatchers.IO){records.save("advanced-dev-certs",next)}
            recorded=next.keys.sorted();picked=""
            "Retired the selected managed local development certificate and private key."
        }
    }
}
@Composable
private fun Bench.advancedOpenApiPanel(){
    var title by remember{mutableStateOf("Local development API")}
    var path by remember{mutableStateOf("/health")}
    var method by remember{mutableStateOf("GET")}
    var status by remember{mutableStateOf("200")}
    var schema by remember{mutableStateOf("{\"type\":\"object\",\"properties\":{\"ok\":{\"type\":\"boolean\"}},\"required\":[\"ok\"]}")}
    var output by remember{mutableStateOf("openapi-local.json")}
    var sourcePath by remember{mutableStateOf("openapi-local.json")}
    var draft by remember{mutableStateOf("")}
    var operations by remember{mutableStateOf<List<Operation>>(emptyList())}
    SectionHeading("OpenAPI contract studio")
    Note("Create one exact operation in OpenAPI 3.0 JSON using the existing bounded schema compiler. Preview or save the reviewed file. Import a saved JSON spec to browse documented operations; external references and unsupported schema features are not executed.")
    OutlinedTextField(title,{title=it.take(100);draft=""},Modifier.fillMaxWidth(),label={Text("API title")},enabled=idle)
    choices(listOf("GET","POST","PUT","PATCH","DELETE"),method){method=it;draft=""}
    OutlinedTextField(path,{path=it.take(500);draft=""},Modifier.fillMaxWidth(),label={Text("Exact route")},enabled=idle)
    OutlinedTextField(status,{status=it.take(3).filter(Char::isDigit);draft=""},Modifier.fillMaxWidth(),label={Text("Expected HTTP status")},enabled=idle)
    OutlinedTextField(schema,{schema=it.take(16000);draft=""},Modifier.fillMaxWidth(),label={Text("Supported JSON response schema")},enabled=idle,minLines=3,maxLines=6)
    task("Validate and preview OpenAPI draft"){
        draft=withContext(Dispatchers.Default){advancedOpenApi(title,method,path,status.toIntOrNull()?:0,schema)}
        operations=withContext(Dispatchers.Default){documentedOperations(draft)}
        "Validated bounded schema for "+operations.size+" generated operation."
    }
    if(draft.isNotBlank()){
        OutlinedTextField(output,{output=it.take(180)},Modifier.fillMaxWidth(),label={Text("New project spec path")},enabled=idle)
        SelectionContainer{Text(draft,style=MaterialTheme.typography.bodySmall)}
        task("Review & save new OpenAPI document"){
            val exact=draft;val location=output
            com.astracode.app.storage.WorkspaceSafety.validatePath(location)
            require(!com.astracode.app.storage.WorkspaceSafety.isReservedPath(location)&&location.endsWith(".json"))
            check(gate.review("Create the validated OpenAPI file?",location+"\n"+exact,"Save OpenAPI"))
            makeFiles(mapOf(location to exact))
            "Saved validated OpenAPI draft."
        }
    }
    OutlinedTextField(sourcePath,{sourcePath=it.take(180)},Modifier.fillMaxWidth(),label={Text("Existing saved OpenAPI JSON path")},enabled=idle)
    task("Preview saved OpenAPI operations"){
        require(ChatTool.READ in enabled())
        val raw=withContext(Dispatchers.IO){requireNotNull(projectText(storage,sourcePath)){"Saved safe specification unavailable."}}
        operations=withContext(Dispatchers.Default){documentedOperations(raw)}
        "Observed "+operations.size+" documented operation(s); browse only, not a full spec conformance proof."
    }
    task("Validate existing exact operation response schema"){
        require(ChatTool.READ in enabled())
        val spec=withContext(Dispatchers.IO){requireNotNull(projectText(storage,sourcePath)){"Saved safe specification unavailable."}}
        withContext(Dispatchers.Default){ApiResponseContract(spec,method,path,status.toIntOrNull()?:0)}
        "Selected existing operation's exact response schema compiled in the supported OpenAPI 3.0 subset."
    }
    operations.take(80).forEach{op->
        Row(Modifier.fillMaxWidth().glass(radius=7).padding(8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Text(op.method,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelLarge)
            Column(Modifier.weight(1f)){Text(op.path);if(op.title.isNotBlank())Note(op.title)}
            TextButton({method=op.method;path=op.path;draft=""},enabled=idle){Text("Select")}
        }
    }
}
