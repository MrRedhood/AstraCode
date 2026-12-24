package com.astracode.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.connectors.MessageActivity
import kotlinx.coroutines.*

private data class ManualWebPreview(val scope:ManualWebScope,val call:ToolCall,val base:ManualWebBaseline?,val directory:String)

@Composable
internal fun ManualWebBridgeDialog(
    initial:WebChat,workspace:String,enabled:Set<ChatTool>,planning:Boolean,
    currentAccess:()->ChatAccess?,close:()->Unit,configure:()->Unit,
){
    val context=LocalContext.current
    val clipboard=LocalClipboardManager.current
    val scope=rememberCoroutineScope()
    val gate=remember(workspace){ToolGate(InterventionLedger(ProjectRecords(context,workspace),"Manual web proposal"))}
    val liveEnabled by rememberUpdatedState(enabled)
    val livePlan by rememberUpdatedState(planning)
    val liveAccess by rememberUpdatedState(currentAccess)
    var site by remember(workspace){mutableStateOf(initial)}
    var tool by remember(workspace){mutableStateOf(ChatTool.CREATE)}
    var target by remember(workspace){mutableStateOf("")}
    var task by remember(workspace){mutableStateOf("")}
    var reference by remember(workspace){mutableStateOf("")}
    var proposal by remember(workspace){mutableStateOf("")}
    var prompt by remember(workspace){mutableStateOf("")}
    var preview by remember(workspace){mutableStateOf<ManualWebPreview?>(null)}
    var status by remember(workspace){mutableStateOf("")}
    var result by remember(workspace){mutableStateOf("")}
    var busy by remember(workspace){mutableStateOf(false)}
    var job by remember(workspace){mutableStateOf<Job?>(null)}
    fun invalidate(){prompt="";preview=null;result="";status=""}
    fun selected()=ManualWebScope(tool,target.trim())
    val host=currentAccess()
    val ready=host?.privateProject==true&&host.webBridgeSnapshot!=null&&host.webBridgeExecute!=null
    fun checkedHost(directory:String):ChatAccess{
        val active=requireNotNull(liveAccess()){"Workspace changed. Start again."}
        check(active.privateProject&&active.directory==directory&&active.webBridgeSnapshot!=null&&active.webBridgeExecute!=null){"Workspace or working folder changed. Start again."}
        return active
    }
    suspend fun policy(chosen:ManualWebScope){
        val rules=withContext(Dispatchers.IO){ProjectAiRuleMemory(context,workspace).read()}
        checkManualWebPolicy(chosen,liveEnabled,livePlan,rules)
    }
    fun failure(error:Exception){status="Not completed: "+com.astracode.connectors.AiSecretRedactor.redact(error.message.orEmpty()).content.take(250)}
    AlertDialog(
        onDismissRequest={if(!busy)close()},
        title={Text("Qwen / DeepSeek · manual local tools")},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("No API key required. Copy your request to an official website yourself, then manually paste one proposed JSON action here. AstraCode never reads the website or sends the prompt or result automatically. Paste only text you intend to share.")
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                WebChat.entries.forEach{choice->FilterChip(site==choice,{site=choice},{Text(choice.title)},enabled=!busy)}
            }
            OutlinedButton({
                if(AstraOfflineNetwork.enabled){status="AstraOffline is enabled. Turn it off to open the official website."}
                else runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(site.url)))}.onFailure{status="No external browser could open the website."}
            },enabled=!busy){Text("Open official website")}
            if(!ready)Text("Open a private project to use local tools.",color=MaterialTheme.colorScheme.error)
            if(planning)Text("Plan mode: only reading is allowed.")
            Text("Select exactly one permitted tool")
            manualWebTools.forEach{choice->
                FilterChip(tool==choice,{tool=choice;target="";invalidate()},{Text(choice.label)},enabled=!busy&&choice in enabled&&(!planning||choice==ChatTool.READ),
                    modifier=Modifier.testTag("manual-web-tool-"+choice.name))
            }
            if(tool !in enabled)TextButton(configure,enabled=!busy){Text("Choose enabled tools")}
            OutlinedTextField(target,{target=it.take(6000);invalidate()},label={Text(if(tool==ChatTool.TERMINAL)"Exact command you permit" else "Exact relative file path")},
                enabled=!busy,modifier=Modifier.fillMaxWidth().testTag("manual-web-target"),singleLine=true)
            if(tool==ChatTool.TERMINAL)Text("Shell commands are not sandboxed. A chosen command can modify files or use the network. Disconnect networking for strict isolation. Only the exact command you enter is accepted; protected AI paths block bridge commands.")
            OutlinedTextField(task,{task=it.take(4000);invalidate()},label={Text("Your task")},enabled=!busy,
                modifier=Modifier.fillMaxWidth().testTag("manual-web-task"),minLines=2,maxLines=4)
            OutlinedTextField(reference,{reference=it.take(24000);invalidate()},label={Text("Optional context you manually choose to share")},enabled=!busy,
                modifier=Modifier.fillMaxWidth().testTag("manual-web-context"),minLines=2,maxLines=5)
            OutlinedButton({
                busy=true;job=scope.launch{
                    try{val chosen=selected();policy(chosen);prompt=manualWebPrompt(chosen,task,reference);status="Review the precise prompt before copying."}
                    catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}
                }
            },enabled=ready&&!busy&&tool in enabled,modifier=Modifier.testTag("manual-web-prepare")){Text("Prepare copyable request")}
            if(prompt.isNotEmpty()){
                SelectionContainer{Text(prompt,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                TextButton({clipboard.setText(AnnotatedString(prompt));status="Copied. Paste it into the site yourself."},enabled=!busy){Text("Copy reviewed request")}
            }
            HorizontalDivider()
            OutlinedTextField(proposal,{proposal=it.take(48001);preview=null;result="";status=""},label={Text("Paste only the JSON proposal")},enabled=!busy,
                modifier=Modifier.fillMaxWidth().testTag("manual-web-proposal"),minLines=3,maxLines=6)
            OutlinedButton({
                busy=true;job=scope.launch{
                    try{
                        val chosen=selected();policy(chosen)
                        val call=parseManualWebProposal(proposal,chosen)
                        val current=requireNotNull(liveAccess())
                        check(current.privateProject)
                        val base=if(call.tool==ChatTool.TERMINAL)null else requireNotNull(current.webBridgeSnapshot).invoke(call.input)
                        checkManualWebBaseline(call,base)
                        preview=ManualWebPreview(chosen,call,base,current.directory)
                        status="Proposal validated locally. Nothing changed."
                    }catch(e:CancellationException){throw e}catch(e:Exception){preview=null;failure(e)}finally{busy=false}
                }
            },enabled=ready&&!busy&&proposal.isNotBlank(),modifier=Modifier.testTag("manual-web-preview")){Text("Validate and preview")}
            preview?.let{exact->
                Text("Proposed: "+exact.call.tool.label,style=MaterialTheme.typography.titleMedium)
                SelectionContainer{Text(exact.call.input,fontFamily=FontFamily.Monospace)}
                exact.base?.let{b->Text(if(b.exists)"Current file: "+b.bytes+" bytes · SHA-256 "+b.digest else "New file does not yet exist.")}
                if(exact.scope.replacementRequired)SelectionContainer{Text(exact.call.replacement,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                if(exact.call.tool==ChatTool.DELETE)Text("Move this exact text file to recoverable Trash; permanent deletion is unavailable.")
                Button({
                    val directory=exact.directory.takeIf{currentAccess()?.directory==it}
                    if(directory==null){status="Workspace changed. Start again."}
                    else{
                        preview=null;busy=true;job=scope.launch{
                            try{
                                val checkHost={checkedHost(directory)}
                                val record:(MessageActivity)->Unit={entry->
                                    checkHost().history?.invoke("Manual web · "+entry.operationLabel+" · "+entry.detail+" · "+if(entry.succeeded)"done" else "failed")
                                }
                                val outcome=executeManualWebProposal(exact.call,exact.base,exact.scope,checkHost,
                                    policy={policy(exact.scope);checkHost()},
                                    approve={title,body,action->gate.review(title,body,action)},
                                    record=record,recordPolicy=record)
                                result=outcome?.text.orEmpty()
                                status=when{outcome==null->"Declined. Nothing executed.";outcome.ok->"Local action completed. Verify result.";else->"Local action did not complete successfully."}
                            }catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}
                        }
                    }
                },enabled=!busy,modifier=Modifier.testTag("manual-web-execute")){Text("Review and execute selected action")}
            }
            if(status.isNotBlank())Text(status,modifier=Modifier.testTag("manual-web-status"))
            if(result.isNotBlank()){
                Text("Local result (not sent to any website)")
                SelectionContainer{Text(result,fontFamily=FontFamily.Monospace)}
                TextButton({clipboard.setText(AnnotatedString(result));status="Copied local result. Review before sharing."},enabled=!busy){Text("Copy reviewed result")}
            }
        }},
        confirmButton={TextButton({if(busy)job?.cancel() else close()}){Text(if(busy)"Cancel operation" else "Close")}}
    )
    gate.pending?.let{pending->ReviewTool(pending)}
}
