package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.astracode.app.storage.WorkspaceSafety
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun Bench.localMcpServerPage() {
    var available by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var selected by remember(run.workspace){mutableStateOf<Set<String>>(emptySet())}
    var filter by remember(run.workspace){mutableStateOf("")}
    var invitation by remember(run.workspace){mutableStateOf("")}
    var message by remember(run.workspace){mutableStateOf("")}
    SectionHeading("Local MCP server")
    Note("Expose only an explicitly selected redacted source snapshot to a compatible MCP agent on this same Android device (for example an authorized local CLI). Loopback HTTP 127.0.0.1 only, random session bearer, strict JSON-RPC, host/origin checks. No project writes, terminal, network or live file access. Session expires after 5 minutes or 64 connections; stop anytime. No plain LAN/public listener.")
    OutlinedButton({
        actionFor(AstraSystem.BRIDGE,"Scan eligible MCP source snapshot") {
            val files=withContext(Dispatchers.IO){projectSources(storage)}
            available=files.toSortedMap().filter{(path,source)->path.length<=240 && !WorkspaceSafety.isReservedPath(path) &&
                runCatching{WorkspaceSafety.validatePath(path)}.isSuccess && source.length<=32000}.entries.take(200)
                .associate{it.key to cleaned(it.value).take(32000)}
            selected=emptySet()
            "Found "+available.size+" bounded redacted eligible sources. Choose up to eight."
        }
    },enabled=idle){Text("Refresh selected-source candidates")}
    OutlinedTextField(filter,{filter=it.take(100)},label={Text("Filter eligible paths")},enabled=idle)
    Note(selected.size.toString()+" selected · showing up to 40 matching paths")
    available.keys.filter{it in selected || it.contains(filter,ignoreCase=true)}.take(40).forEach{path->
        Row {
            Checkbox(path in selected,{checked->selected=if(checked)selected+path else selected-path},enabled=idle && (path in selected || selected.size<8))
            Text(path,Modifier.weight(1f))
        }
    }
    Button({
        val exact=available.filterKeys{it in selected}
        run.launch(owner,"Serve reviewed local MCP source snapshot") {
            require(ChatTool.READ in enabled())
            require(exact.isNotEmpty() && exact.size<=8 && !dirty())
            val details=exact.entries.joinToString("\n"){it.key+" · "+it.value.length+" characters · SHA "+contentId(it.value.toByteArray())}
            check(gate.review("Expose selected redacted source snapshot?",
                "Loopback only: compatible local MCP clients holding one random bearer may list, read or literally search the selected redacted text below. No live reads or mutations.\n"+details+
                    "\nSession ends after 5 minutes or 64 connections.","Start local server"))
            var session:McpLocalServer?=null
            try {
                withContext(Dispatchers.IO){session=McpLocalServer(exact)}
                val local=requireNotNull(session)
                invitation=JSONObject().put("url","http://127.0.0.1:"+local.port+"/mcp")
                    .put("headers",JSONObject().put("Authorization","Bearer "+local.bearer)).toString(2)
                message="MCP source snapshot server active."
                cancellableTransfer(local){ensure->local.serve(300){ensure();check(ChatTool.READ in run.enabled()){"Read scope revoked."}}}
                message="MCP local server ended."
            } finally {invitation="";session?.close()}
        }
    },enabled=idle && selected.isNotEmpty()){Text("Review and start loopback MCP server")}
    if(invitation.isNotBlank()) {
        Note("Client configuration (secret session bearer). Copy only into your trusted local MCP client. Do not share publicly.")
        SelectionContainer{Text(invitation)}
        TextButton(run::cancel){Text("Stop MCP server")}
    }
    TextButton({available=emptyMap();selected=emptySet();message="In-memory source candidates cleared."},enabled=idle){Text("Clear source selection")}
    if(message.isNotBlank())Note(message)
}
