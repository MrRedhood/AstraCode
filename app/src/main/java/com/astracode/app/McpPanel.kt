package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun Bench.mcpPage() {
    val runtime=run.shelf.mcp
    var endpoint by remember(run.workspace){mutableStateOf("")}
    var bearer by remember(run.workspace){mutableStateOf("")}
    var protocol by remember(run.workspace){mutableStateOf(McpProtocol.MODERN)}
    var toolName by remember(run.workspace){mutableStateOf("")}
    var arguments by remember(run.workspace){mutableStateOf("{}")}
    var resourceUri by remember(run.workspace){mutableStateOf("")}
    var promptName by remember(run.workspace){mutableStateOf("")}
    var promptArgs by remember(run.workspace){mutableStateOf("{}")}
    var localMode by remember(run.workspace){mutableStateOf(false)}
    var localProtocol by remember(run.workspace){mutableStateOf(McpProtocol.LEGACY)}
    var localRuntime by remember(run.workspace){mutableStateOf("python")}
    var localScript by remember(run.workspace){mutableStateOf("")}
    var localArgs by remember(run.workspace){mutableStateOf("[]")}
    var oauthMode by remember(run.workspace){mutableStateOf(false)}
    var oauthMeta by remember(run.workspace){mutableStateOf("")}
    var oauthResource by remember(run.workspace){mutableStateOf<McpProtectedResource?>(null)}
    var oauthIssuer by remember(run.workspace){mutableStateOf("")}
    var oauthClient by remember(run.workspace){mutableStateOf("")}
    var oauthScopes by remember(run.workspace){mutableStateOf("")}
    SectionHeading("MCP external tools")
    Note("Connect an explicitly selected public HTTPS MCP endpoint or trusted local Python/Node stdio server. Bounded text tools/resources/prompts, exact schema recheck and fresh approval. Local process has app access and is not a sandbox; lifetime limited to five minutes, no inherited token environment. Public native OAuth with registered client ID, PKCE S256 and loopback callback is supported. Modern form input uses explicit reviewed user responses; no automatic answer, secret form, server sampling or deprecated roots. Modern one-shot change subscriptions invalidate the affected catalog; supported resource templates and explicit completions. Arbitrary schema dialects and automatic token refresh are not enabled. No automatic remote calls.")
    choices(listOf("Public HTTPS","Local stdio"),if(localMode)"Local stdio" else "Public HTTPS"){localMode=it=="Local stdio"}
    if(localMode){
        choices(McpProtocol.entries.map{it.version},localProtocol.version){value->localProtocol=McpProtocol.entries.single{it.version==value}}
        choices(listOf("python","node"),localRuntime){localRuntime=it}
        OutlinedTextField(localScript,{localScript=it.take(240)},label={Text("Trusted workspace script path")},enabled=idle)
        OutlinedTextField(localArgs,{localArgs=it.take(2000)},label={Text("Script arguments JSON array")},enabled=idle)
        operatingTask(AstraSystem.BRIDGE,"Review and connect local MCP process",localScript.isNotBlank()){
            require(ChatTool.TERMINAL in enabled() && ChatTool.READ in enabled())
            check(!dirty() && !pending)
            val root=projectRoot();val command=LocalMcpCommand(localRuntime,localScript,parseLocalMcpArgs(localArgs))
            val script=File(root,command.script);require(script.canonicalFile==script.absoluteFile && script.isFile && script.length() in 1..1024*1024)
            val sha=withContext(Dispatchers.IO){script.inputStream().use{cacheDigest(it)}}
            val label="Local stdio "+command.runtime+" · "+command.script
            check(gate.review("Start trusted local MCP process?",label+"\nProtocol "+localProtocol.version+"\nScript SHA "+sha+"\nArguments: "+command.args.joinToString()+"\nLocal process has app/project access and may use network. No shell wrapper or inherited credential environment. Five-minute maximum; exact tool calls separately reviewed.","Start stdio"))
            require(withContext(Dispatchers.IO){script.inputStream().use{cacheDigest(it)}}==sha)
            var transport:LocalMcpStdioTransport?=null
            try{
                withContext(Dispatchers.IO){transport=LocalMcpStdioTransport.start(app,root,command)}
                runtime.connectLocal(label,requireNotNull(transport),localProtocol);transport=null
                "Connected to local stdio server; "+runtime.tools.size+" supported tools discovered."
            }finally{transport?.close()}
        }
    }else{
    OutlinedTextField(endpoint,{endpoint=it.take(1200);oauthResource=null;oauthIssuer=""},label={Text("MCP HTTPS endpoint")},singleLine=true,enabled=idle)
    FilterChip(oauthMode,{oauthMode=!oauthMode;bearer=""},{Text("OAuth native browser sign-in")},enabled=idle)
    if(!oauthMode){
    OutlinedTextField(bearer,{bearer=it.take(4096)},label={Text("Optional session-only bearer")},singleLine=true,
        visualTransformation=PasswordVisualTransformation(),enabled=idle)
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        FilterChip(protocol==McpProtocol.MODERN,{protocol=McpProtocol.MODERN},{Text("2026-07-28")},enabled=idle)
        FilterChip(protocol==McpProtocol.LEGACY,{protocol=McpProtocol.LEGACY},{Text("Legacy 2025")},enabled=idle)
    }
    operatingTask(AstraSystem.BRIDGE,"Connect and discover",endpoint.isNotBlank()) {
        require(ChatTool.WEB in enabled()) { "Enable Web access to connect MCP." }
        val destination=mcpEndpoint(endpoint).toString()
        val token=bearer;val revision=protocol
        try {
        check(gate.review("Connect to MCP server?",
            destination+"\nProtocol: "+revision.version+"\nSession bearer: "+(if(token.isBlank())"none" else "included (value hidden)")+
                "\nRequests capability, tool, resource and prompt metadata only. No project files sent.","Connect"))
        runtime.connect(destination,revision,token)
        } finally { bearer="" }
        "Connected for local discovery · "+runtime.tools.size+" supported text tools. No tool executed."
    }
    }else{
        Note("Use a public native OAuth client ID registered by your MCP provider, with loopback redirect and no client secret. AstraCode discovers exact protected-resource/issuer metadata, uses external browser sign-in and state/PKCE checks; tokens remain session-only. No refresh, dynamic registration or password interception.")
        OutlinedTextField(oauthMeta,{oauthMeta=it.take(1200);oauthResource=null;oauthIssuer=""},label={Text("Optional protected-resource metadata URL")},enabled=idle)
        operatingTask(AstraSystem.BRIDGE,"Review OAuth resource discovery",endpoint.isNotBlank()){
            require(ChatTool.WEB in enabled())
            val resource=mcpEndpoint(endpoint);val metadata=if(oauthMeta.isBlank())mcpResourceMetadataUrl(resource) else mcpEndpoint(oauthMeta)
            check(gate.review("Discover MCP protected resource?",metadata.toString()+"\nExpected resource "+resource+"\nPublic metadata only; no token or project content.","Discover"))
            oauthResource=discoverMcpResource(resource,metadata);oauthIssuer=oauthResource?.issuers?.singleOrNull()?.toString().orEmpty()
            "Protected resource verified; select authorized issuer."
        }
        oauthResource?.takeIf{runCatching{it.resource==mcpEndpoint(endpoint)}.getOrDefault(false)}?.let{resource->
            choices(resource.issuers.map{it.toString()},oauthIssuer){oauthIssuer=it}
            OutlinedTextField(oauthClient,{oauthClient=it.take(500)},label={Text("Registered public client ID")},enabled=idle)
            Note("Advertised scopes: "+resource.scopes.joinToString())
            OutlinedTextField(oauthScopes,{oauthScopes=it.take(1000)},label={Text("Exact scopes, separated by spaces")},enabled=idle)
            Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                FilterChip(protocol==McpProtocol.MODERN,{protocol=McpProtocol.MODERN},{Text("2026-07-28")},enabled=idle)
                FilterChip(protocol==McpProtocol.LEGACY,{protocol=McpProtocol.LEGACY},{Text("Legacy 2025")},enabled=idle)
            }
            operatingTask(AstraSystem.BRIDGE,"Review OAuth browser sign-in",oauthIssuer.isNotBlank()&&oauthClient.isNotBlank()){
                require(ChatTool.WEB in enabled())
                val issuer=mcpEndpoint(oauthIssuer);require(issuer in resource.issuers)
                check(gate.review("Discover selected authorization issuer?",mcpIssuerMetadataUrl(issuer).toString()+"\nNo token or project content.","Discover issuer"))
                val metadata=discoverMcpIssuer(issuer)
                val scopes=oauthScopes.split(Regex("\\s+")).filter{it.isNotBlank()}.toSet()
                require(resource.scopes.isEmpty()||resource.scopes.containsAll(scopes))
                val loop=withContext(Dispatchers.IO){McpOauthLoopback()}
                try{
                    val request=loop.request(metadata,resource.resource,oauthClient,scopes)
                    check(gate.review("Authorize native MCP sign-in?",metadata.authorization.toString()+"\nIssuer "+metadata.issuer+"\nExact token endpoint "+metadata.token+
                        "\nResource "+resource.resource+"\nClient "+request.clientId+"\nScopes "+scopes.joinToString()+"\nRedirect "+request.redirect+"\nExternal browser sign-in; PKCE authorization code exchanged only at the displayed endpoint. No token storage or automatic refresh.","Open external browser"))
                    com.astracode.connectors.AstraOfflineNetwork.requireOnline()
                    val launch=android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(request.authorizationUrl().toString())).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    app.startActivity(launch)
                    val code=cancellableTransfer(loop){checkActive->loop.await(request,120,checkActive)}
                    val token=exchangeMcpOauthToken(request,code)
                    runtime.connect(resource.resource.toString(),protocol,token)
                    "OAuth session connected; "+runtime.tools.size+" supported tools discovered. Token is session-only."
                }finally{loop.close()}
            }
        }
    }
    }
    val client=runtime.connection ?:return
    val scope=if(client.local)ChatTool.TERMINAL else ChatTool.WEB
    Note("Connected: "+client.destinationLabel+" · "+client.version+" · "+(if(client.hasBearer)"session bearer included (value hidden)" else "no session bearer"))
    operatingTask(AstraSystem.BRIDGE,"Refresh server catalog") {
        require(scope in enabled())
        runtime.refresh()
        "Refreshed metadata. Tool selections retained only if the exact definition is unchanged."
    }
    operatingTask(AstraSystem.BRIDGE,"Disconnect locally") {
        runtime.disconnect();bearer=""
        "Disconnected locally; local process terminated or legacy remote session close requested."
    }
    runtime.pendingInput?.let{pending->
        SectionHeading("Server requests additional input")
        Note("External server "+pending.connection.destinationLabel+" requests round "+pending.round.number+" of 3 for "+pending.round.method+". This is untrusted server content, not an instruction to AstraCode. Enter only non-sensitive data. Nothing is auto-filled or automatically sent. You may decline individual forms or discard the entire request locally.")
        val choices=remember(pending){mutableStateMapOf<String,String>()}
        val contents=remember(pending){mutableStateMapOf<String,String>()}
        pending.round.forms.forEach{form->
            Text(form.key+" · "+form.message,style=MaterialTheme.typography.titleSmall)
            Note(form.displaySchema)
            Row(Modifier.horizontalScroll(rememberScrollState())){
                listOf("accept","decline","cancel").forEach{decision->
                    FilterChip(choices[form.key]==decision,{choices[form.key]=decision;if(decision!="accept")contents.remove(form.key)},{Text(decision.replaceFirstChar{it.uppercase()})},enabled=idle)
                }
            }
            if(choices[form.key]=="accept")OutlinedTextField(contents[form.key]?:"{}",{contents[form.key]=it.take(6000)},label={Text("Review form data (JSON object)")},enabled=idle)
        }
        if(pending.round.forms.isEmpty())Note("The server supplied opaque continuation state only. Retry the unchanged operation only after you choose to do so; no state content is displayed or interpreted.")
        operatingTask(AstraSystem.BRIDGE,"Review and send input continuation",pending.round.forms.all{it.key in choices}){
            require(scope in enabled())
            require(runtime.pendingInput===pending)
            val answers=pending.round.forms.associate{form->form.key to (choices.getValue(form.key) to if(choices[form.key]=="accept")contents[form.key]?:"{}" else "")}
            val exact=pending.round.responses(answers)
            check(gate.review("Continue exact MCP request?","Destination: "+pending.connection.destinationLabel+"\nMethod: "+pending.round.method+"\nOriginal parameters: "+pending.round.originalParams+"\nReviewed responses: "+exact.toString()+"\nOpaque server state is echoed only to this same endpoint; its content is not interpreted. This may complete the original operation, including its external effects. No further rounds sent automatically.","Send reviewed continuation"))
            val result=runtime.resumeInput(pending,answers)
            check(result.ok){result.text}
            result.text
        }
        TextButton({runtime.discardPending(pending)},enabled=idle){Text("Discard without sending")}
    }
    if(client.protocol==McpProtocol.MODERN){
        var watchTools by remember(client){mutableStateOf("tools" in client.capabilities)}
        var watchPrompts by remember(client){mutableStateOf(false)}
        var watchResources by remember(client){mutableStateOf(false)}
        var watchSelected by remember(client){mutableStateOf(false)}
        SectionHeading("Listen for catalog changes")
        Note("Listen on the explicitly connected server for the next chosen notification, at most 40 seconds. No remote action, automatic resource read or automatic reconnect. An affected catalog is invalidated; refresh before use.")
        if("tools" in client.capabilities)FilterChip(watchTools,{watchTools=!watchTools},{Text("Tool list changes")},enabled=idle)
        if("prompts" in client.capabilities)FilterChip(watchPrompts,{watchPrompts=!watchPrompts},{Text("Prompt list changes")},enabled=idle)
        if("resources" in client.capabilities)FilterChip(watchResources,{watchResources=!watchResources},{Text("Resource list changes")},enabled=idle)
        if(runtime.resources.any{it.uri==resourceUri})FilterChip(watchSelected,{watchSelected=!watchSelected},{Text("Selected resource update")},enabled=idle)
        val filter=McpNoticeFilter(watchTools,watchPrompts,watchResources,if(watchSelected && runtime.resources.any{it.uri==resourceUri})setOf(resourceUri) else emptySet())
        operatingTask(AstraSystem.BRIDGE,"Review and listen once",filter.any){
            require(scope in enabled())
            check(gate.review("Listen for selected MCP notifications?",client.destinationLabel+"\nFilter: "+filter.encode()+"\nBounded one-shot listener. No tool calls, data sharing beyond this filter, automatic reads or retries.","Listen"))
            val receipt=runtime.listen(client,filter)
            "Acknowledged filter: "+receipt.granted.encode()+"\n"+(receipt.notice?.let{it.method+(it.uri?.let{uri->" · "+uri}?:"")+" · relevant catalog invalidated"}?:if(receipt.graceful)"Server closed gracefully without a change." else "Server acknowledged no supported requested categories.")
        }
    }
    runtime.warnings.forEach{Note(it)}
    if(runtime.tools.isNotEmpty()) {
        SectionHeading("Discovered tools")
        Note("Allow model access only to selected tool definitions. Every actual remote call independently reviews exact destination and arguments; a catalog refresh detects changed schemas before dispatch.")
        runtime.tools.forEach { tool ->
            Text(tool.name,style=MaterialTheme.typography.titleSmall)
            if(tool.description.isNotBlank())Note(tool.description)
            Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                FilterChip(tool.name==toolName,{toolName=tool.name;arguments="{}"},{Text("Manual call")},enabled=idle)
                FilterChip(runtime.selected[tool.name]==tool.digest,{
                    runCatching { runtime.select(tool.name,runtime.selected[tool.name]!=tool.digest) }
                        .onFailure { report=it.message.orEmpty() }
                },{Text("Allow model discovery")},enabled=idle && tool.input.summary.length<=3500)
            }
        }
        val selectedTool=runtime.tools.singleOrNull{it.name==toolName}
        if(selectedTool!=null) {
            Note(selectedTool.input.summary.take(3000)+(if(selectedTool.input.summary.length>3000)" [schema excerpt]" else ""))
            OutlinedTextField(arguments,{arguments=it.take(6000)},label={Text("Tool arguments (JSON)")},enabled=idle)
            operatingTask(AstraSystem.BRIDGE,"Review and run MCP tool") {
                require(scope in enabled())
                val selection=requireNotNull(runtime.snapshot(toolName,false));val exact=arguments
                val headers=selection.tool.compile(exact,selection.connection.protocol==McpProtocol.MODERN)
                check(gate.review("Send exact MCP tool call?",
                    selection.connection.destinationLabel+"\nTool: "+selection.tool.name+"\nArguments:\n"+exact+
                        "\nMirrored argument headers: "+headers.keys.joinToString().ifBlank{"none"}+
                        "\nMCP tool may change data; a local process has workspace access. Recheck catalog digest before call. Result displayed locally.","Send request"))
                val outcome=runtime.call(selection,exact,false)
                check(outcome.ok){outcome.text}
                "Server reported completion.\n"+outcome.text
            }
        }
    }
    if(runtime.resources.isNotEmpty()) {
        SectionHeading("Remote resources")
        choices(runtime.resources.map{it.uri},resourceUri){resourceUri=it}
        operatingTask(AstraSystem.BRIDGE,"Read selected remote resource",runtime.resources.any{it.uri==resourceUri}) {
            require(scope in enabled())
            val selection=requireNotNull(runtime.connection);val exact=resourceUri
            check(gate.review("Read remote MCP resource?",selection.destinationLabel+"\nResource: "+exact+"\nURI is sent to this server and never opened locally.","Read"))
            runtime.resource(selection,exact)
        }
    }
    if(runtime.templates.isNotEmpty()){
        var templateId by remember(client){mutableStateOf("")}
        var templateArgs by remember(templateId){mutableStateOf("{}")}
        SectionHeading("Resource URI templates")
        choices(runtime.templates.map{it.uriTemplate},templateId){templateId=it}
        runtime.templates.singleOrNull{it.uriTemplate==templateId}?.let{template->
            Note("Variables: "+template.variables.joinToString()+" · Only simple named substitutions; values are percent encoded. Never opens URI locally.")
            OutlinedTextField(templateArgs,{templateArgs=it.take(6000)},label={Text("Resource template values (JSON object)")},enabled=idle)
            operatingTask(AstraSystem.BRIDGE,"Review and read templated resource"){
                require(scope in enabled())
                val values=mcpStringMap(templateArgs)
                val uri=template.expand(values)
                check(gate.review("Read expanded MCP resource?",client.destinationLabel+"\nExact URI: "+uri+"\nNo local file opened; response stays untrusted.","Read resource"))
                runtime.templateResource(client,template,values)
            }
            if("completions" in client.capabilities)mcpCompletionForm(client,scope,template.uriTemplate,template.variables){argument,prefix,context->runtime.completeTemplate(client,template,argument,prefix,context)}
        }
    }
    if(runtime.prompts.isNotEmpty()) {
        SectionHeading("Remote prompt templates")
        choices(runtime.prompts.map{it.name},promptName){promptName=it;promptArgs="{}"}
        runtime.prompts.singleOrNull{it.name==promptName}?.let{item->
            Note("Arguments: "+item.args.joinToString()+" · Required: "+item.required.joinToString())
            OutlinedTextField(promptArgs,{promptArgs=it.take(6000)},label={Text("Template arguments (JSON)")},enabled=idle)
            operatingTask(AstraSystem.BRIDGE,"Retrieve selected prompt reference") {
                require(scope in enabled())
                val selection=requireNotNull(runtime.connection);val exactName=promptName;val exactArgs=promptArgs
                check(gate.review("Retrieve remote prompt?",selection.destinationLabel+"\nPrompt: "+exactName+"\nArguments:\n"+exactArgs+
                    "\nResult is untrusted local reference text, not automatically applied as AI instructions.","Retrieve"))
                runtime.prompt(selection,exactName,exactArgs)
            }
            if("completions" in client.capabilities)mcpCompletionForm(client,scope,item.name,item.args){argument,prefix,context->runtime.completePrompt(client,item.name,argument,prefix,context)}
        }
    }
}

private fun mcpStringMap(raw:String):Map<String,String>{
    require(raw.length<=6000 && cleaned(raw)==raw)
    val map=ContractJson(raw).parse() as? Map<*,*> ?:error("Use a JSON object of text values.")
    return map.entries.associate{(key,value)->(key as? String ?:error("Invalid key")) to (value as? String ?:error("Values must be text"))}
}
@Composable private fun Bench.mcpCompletionForm(client:McpConnection,scope:ChatTool,reference:String,fields:Set<String>,request:suspend (String,String,Map<String,String>)->McpCompletionResult){
    if(fields.isEmpty())return
    var argument by remember(reference){mutableStateOf(fields.firstOrNull().orEmpty())}
    var prefix by remember(reference){mutableStateOf("")}
    var context by remember(reference){mutableStateOf("{}")}
    Note("Explicit completion suggestions are untrusted text, never automatically applied or sent as instructions.")
    choices(fields.toList(),argument){argument=it}
    OutlinedTextField(prefix,{prefix=it.take(500)},label={Text("Argument prefix")},enabled=idle)
    OutlinedTextField(context,{context=it.take(6000)},label={Text("Other resolved arguments (JSON)")},enabled=idle)
    operatingTask(AstraSystem.BRIDGE,"Review and request completion",argument in fields){
        require(scope in enabled())
        val exactPrefix=prefix;val exactContext=mcpStringMap(context);val exactArgument=argument
        check(gate.review("Request MCP argument suggestions?",client.destinationLabel+"\nReference: "+reference+"\nArgument: "+exactArgument+"\nPrefix: "+exactPrefix+"\nContext: "+org.json.JSONObject(exactContext),"Request suggestions"))
        val result=request(exactArgument,exactPrefix,exactContext)
        result.values.joinToString("\n").ifBlank{"No suggestions."}+(if(result.hasMore)"\nAdditional values may exist." else "")
    }
}
