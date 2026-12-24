package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.astracode.app.storage.WorkspaceSafety
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files

@Composable
internal fun Bench.acpPage() {
    var argv by remember(run.workspace){mutableStateOf("")}
    var prompt by remember(run.workspace){mutableStateOf("")}
    var existingHome by remember(run.workspace){mutableStateOf(false)}
    var sources by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var picked by remember(run.workspace){mutableStateOf<Set<String>>(emptySet())}
    var filter by remember(run.workspace){mutableStateOf("")}
    var answer by remember(run.workspace){mutableStateOf<AcpPromptResult?>(null)}
    SectionHeading("Agent Client Protocol · v1")
    Note("Connect a separately installed trusted ACP-compatible coding agent via newline JSON-RPC stdio. Specify absolute executable and exact argv; authenticate that agent separately if required. AstraCode uses a temporary scratch folder with selected redacted source copies; the agent process itself is NOT OS-sandboxed and could act with its process permissions. Only use trusted binaries. Client file writes, terminal and permission approvals are refused; no AstraCode API keys passed. Agent charges may apply.")
    OutlinedTextField(argv,{argv=it.take(8000)},label={Text("Trusted command JSON argv (absolute executable)")},enabled=idle)
    Row {Checkbox(existingHome,{existingHome=it},enabled=idle);Text("Allow agent to use inherited HOME for its own configuration (not AstraCode keys)") }
    OutlinedTextField(prompt,{prompt=it.take(6000)},label={Text("Advisory coding request")},enabled=idle)
    OutlinedButton({
        actionFor(AstraSystem.BRIDGE,"Scan eligible ACP source snapshots") {
            val files=withContext(Dispatchers.IO){projectSources(storage)}
            sources=files.toSortedMap().filter{(path,value)->path.length<=240 && value.length<=32000 &&
                !WorkspaceSafety.isReservedPath(path) && runCatching{WorkspaceSafety.validatePath(path)}.isSuccess}
                .entries.take(200).associate{it.key to cleaned(it.value).take(32000)}
            picked=emptySet()
            "Select up to eight source copies or continue without project sources."
        }
    },enabled=idle){Text("Choose optional source snapshot")}
    OutlinedTextField(filter,{filter=it.take(100)},label={Text("Filter source paths")},enabled=idle)
    sources.keys.filter{it in picked || it.contains(filter,ignoreCase=true)}.take(40).forEach{path->
        Row {Checkbox(path in picked,{checked->picked=if(checked)picked+path else picked-path},enabled=idle && (path in picked || picked.size<8));Text(path,Modifier.weight(1f))}
    }
    Button({
        val commandText=argv;val request=prompt;val selected=sources.filterKeys{it in picked};val home=existingHome
        actionFor(AstraSystem.BRIDGE,"Run reviewed ACP advisory prompt") {
            com.astracode.connectors.AstraOfflineNetwork.requireOnline()
            require(ChatTool.TERMINAL in enabled() && (selected.isEmpty() || ChatTool.READ in enabled()))
            val args=acpCommand(commandText)
            val executable=File(args.first()).canonicalFile
            require(executable.isFile && executable.canExecute() && executable.length() in 1..(150L*1024*1024)){"Trusted executable inaccessible or unsupported size."}
            val binarySha=withContext(Dispatchers.IO){executable.inputStream().use{digestStream(it)}}
            val exactArgs=listOf(executable.path)+args.drop(1)
            check(gate.review("Launch trusted ACP agent?",
                "Executable "+executable.path+" · SHA-256 "+binarySha+"\nExact argv: "+org.json.JSONArray(exactArgs).toString()+
                    "\nInherited HOME: "+home+"\nSelected redacted scratch files:\n"+selected.entries.joinToString("\n"){it.key+" · SHA "+contentId(it.value.toByteArray())}+
                    "\nUser prompt:\n"+request+"\nLocal binary is not sandboxed. Agent uses its own configured account and may incur charges. AstraCode refuses write/terminal/permission requests.","Launch advisory session"))
            val external=com.astracode.connectors.AstraOfflineNetwork.beginExternal()
            var scratch:File?=null;var wire:AcpProcessWire?=null
            try {
                val approved=withContext(Dispatchers.IO) {
                    require(executable.inputStream().use{digestStream(it)}==binarySha){"Executable changed; nothing launched."}
                    val root=Files.createTempDirectory(app.cacheDir.toPath(),"acp-scratch-").toFile()
                    scratch=root
                    val mapped=prepareAcpSources(root,selected)
                    wire=openAcpProcess(exactArgs,root,home)
                    mapped
                }
                val session=requireNotNull(wire)
                val root=requireNotNull(scratch)
                answer=cancellableTransfer(session){ensure->
                    AcpV1Client(session,approved).prompt(root.canonicalPath,request){ensure();check(ChatTool.TERMINAL in run.enabled() && (selected.isEmpty() || ChatTool.READ in run.enabled()))}
                }
                "ACP v1 agent returned "+requireNotNull(answer).stop+". Response is advisory; tool activity reported by external agent is not independently verified."
            } finally {
                try{wire?.close()}finally{external.close()}
                withContext(NonCancellable+Dispatchers.IO){scratch?.let{runCatching{deleteAcpScratch(it)}}}
            }
        }
    },enabled=idle && argv.isNotBlank() && prompt.isNotBlank()){Text("Review and run ACP prompt")}
    answer?.let { result->
        Note("Agent stop reason: "+result.stop)
        Note("External agent reports (not verified):")
        result.agentReported.forEach{Note(it)}
        SelectionContainer{Text(result.text.ifBlank{"No text response returned."})}
        TextButton({answer=null},enabled=idle){Text("Clear advisory response")}
    }
}
