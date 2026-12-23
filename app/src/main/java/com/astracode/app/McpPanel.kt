package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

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
    SectionHeading("MCP external tools")
    Note("Connect an explicitly selected public HTTPS MCP endpoint. Supports bounded text tool, resource and prompt operations for selected protocol versions. Bearer remains only in memory for this workspace session. Unsupported schema, OAuth login, stdio, subscriptions and server requests for sampling or additional input are not enabled. No automatic remote calls.")
    OutlinedTextField(endpoint,{endpoint=it.take(1200)},label={Text("MCP HTTPS endpoint")},singleLine=true,enabled=idle)
    OutlinedTextField(bearer,{bearer=it.take(4096)},label={Text("Optional session-only bearer")},singleLine=true,
        visualTransformation=PasswordVisualTransformation(),enabled=idle)
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        FilterChip(protocol==McpProtocol.MODERN,{protocol=McpProtocol.MODERN},{Text("2026-07-28")},enabled=idle)
        FilterChip(protocol==McpProtocol.LEGACY,{protocol=McpProtocol.LEGACY},{Text("Legacy 2025")},enabled=idle)
    }
    task("Connect and discover",endpoint.isNotBlank()) {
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
    val client=runtime.connection ?:return
    Note("Connected: "+client.endpoint.toString()+" · "+client.version+" · "+(if(client.hasBearer)"session bearer included (value hidden)" else "no session bearer"))
    task("Refresh server catalog") {
        require(ChatTool.WEB in enabled())
        runtime.refresh()
        "Refreshed metadata. Tool selections retained only if the exact definition is unchanged."
    }
    task("Disconnect locally") {
        runtime.disconnect();bearer=""
        "Disconnected locally; any legacy remote session may expire on the server."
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
            task("Review and run MCP tool") {
                require(ChatTool.WEB in enabled())
                val selection=requireNotNull(runtime.snapshot(toolName,false));val exact=arguments
                val headers=selection.tool.compile(exact,selection.connection.protocol==McpProtocol.MODERN)
                check(gate.review("Send exact remote tool call?",
                    selection.connection.endpoint.toString()+"\nTool: "+selection.tool.name+"\nArguments:\n"+exact+
                        "\nMirrored argument headers: "+headers.keys.joinToString().ifBlank{"none"}+
                        "\nRemote tool may change external data. Recheck catalog digest before call. Result displayed locally.","Send request"))
                val outcome=runtime.call(selection,exact,false)
                (if(outcome.ok)"Server reported completion.\n" else "Tool did not report a verified success.\n")+outcome.text
            }
        }
    }
    if(runtime.resources.isNotEmpty()) {
        SectionHeading("Remote resources")
        choices(runtime.resources.map{it.uri},resourceUri){resourceUri=it}
        task("Read selected remote resource",runtime.resources.any{it.uri==resourceUri}) {
            require(ChatTool.WEB in enabled())
            val selection=requireNotNull(runtime.connection);val exact=resourceUri
            check(gate.review("Read remote MCP resource?",selection.endpoint.toString()+"\nResource: "+exact+"\nURI is sent to this server and never opened locally.","Read"))
            runtime.resource(selection,exact)
        }
    }
    if(runtime.prompts.isNotEmpty()) {
        SectionHeading("Remote prompt templates")
        choices(runtime.prompts.map{it.name},promptName){promptName=it;promptArgs="{}"}
        runtime.prompts.singleOrNull{it.name==promptName}?.let{item->
            Note("Arguments: "+item.args.joinToString()+" · Required: "+item.required.joinToString())
            OutlinedTextField(promptArgs,{promptArgs=it.take(6000)},label={Text("Template arguments (JSON)")},enabled=idle)
            task("Retrieve selected prompt reference") {
                require(ChatTool.WEB in enabled())
                val selection=requireNotNull(runtime.connection);val exactName=promptName;val exactArgs=promptArgs
                check(gate.review("Retrieve remote prompt?",selection.endpoint.toString()+"\nPrompt: "+exactName+"\nArguments:\n"+exactArgs+
                    "\nResult is untrusted local reference text, not automatically applied as AI instructions.","Retrieve"))
                runtime.prompt(selection,exactName,exactArgs)
            }
        }
    }
}
