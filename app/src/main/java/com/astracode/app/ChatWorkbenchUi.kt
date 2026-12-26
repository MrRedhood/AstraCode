package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiConversationMessage
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.isStandaloneLiteralPrompt
import com.astracode.ui.theme.glass
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Locale

/** Preview of the draft route only; the actual provider request is still assembled upon Send. */
internal enum class ChatDraftScope(val label:String,val explanation:String) {
    Empty("Context","Enter a draft to see how it would be handled."),
    Literal("Prompt only","This standalone greeting or capability question is eligible for the literal API path, without AstraCode-added chat/project memory, skill instructions or tools. The provider still has its required request envelope and may bill tokens."),
    GuidedLiteral("Thinking prompt","This standalone message includes one explicit thinking instruction; no chat/project history, skills or tools are added."),
    LocalCommand("Local command","This command opens a local AstraCode action or panel; it does not itself post a chat request."),
    Development("Development context","A small recent dialogue window, explicitly shared project rules or notes, chosen skills and enabled tools may be sent. Older dialogue and inherited skills are retrieved only on demand when available."),
    Plan("Read-only plan","Read-only planning uses a small dialogue window and permitted inspection tools. Completion does not authorize implementation; choose Draft implementation and Send separately."),
    Team("Team context","Selected agents receive reviewed role-specific requests. Multiple provider requests can incur additional usage."),
    Cli("CLI context","This request uses your configured CLI; local command tools and provider billing depend on that CLI."),
}

private val localScopeCommands=setOf("/mission","/auto","/help","/new","/models","/model","/provider","/history","/settings")

internal fun chatDraftScope(draft:String,attachments:Int,plan:Boolean,team:Boolean,cli:Boolean):ChatDraftScope {
    val raw=draft.trim()
    if(raw.isEmpty()&&attachments==0)return ChatDraftScope.Empty
    if(raw.substringBefore(' ').lowercase(Locale.ROOT) in localScopeCommands)return ChatDraftScope.LocalCommand
    return when {
        team -> ChatDraftScope.Team
        plan -> ChatDraftScope.Plan
        cli -> ChatDraftScope.Cli
        attachments==0&&isStandaloneLiteralPrompt(raw) -> ChatDraftScope.Literal
        else -> ChatDraftScope.Development
    }
}

@Composable
internal fun ChatDraftScopeDetails(scope:ChatDraftScope,draftChars:Int,attachments:Int,tools:Int,sending:Boolean) {
    Column(Modifier.fillMaxWidth().glass(radius=16).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Icon(Icons.Outlined.Layers,null,tint=MaterialTheme.colorScheme.secondary)
            Text("Draft scope · "+scope.label,style=MaterialTheme.typography.titleSmall,
                modifier=Modifier.testTag("chat-draft-scope-details"))
        }
        Text(if(sending)"An active request is underway. This describes the unsent composer, not its in-flight payload." else scope.explanation,
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Note("$draftChars typed characters · $attachments selected attachments" +
            if(scope in setOf(ChatDraftScope.Development,ChatDraftScope.Plan,ChatDraftScope.Team,ChatDraftScope.Cli))" · $tools enabled tool settings" else "")
        Note("Draft size is not a token count. No provider request is made by opening this view.")
    }
}

@Composable
internal fun ChatSelectedContextSize(layers:ChatContextLayers,followUp:String?) {
    val visible=layers.visibleLayers()
    val bytes=layers.wireText().toByteArray(Charsets.UTF_8).size
    Column(Modifier.fillMaxWidth().glass(radius=14).padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("Recorded memory · $bytes UTF-8 bytes",style=MaterialTheme.typography.titleSmall,
            modifier=Modifier.testTag("chat-selected-context-size"))
        visible.forEach{(name,body)->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Text(name,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                Text(body.toByteArray(Charsets.UTF_8).size.toString()+" B",style=MaterialTheme.typography.labelMedium)
            }
        }
        followUp?.let{Note("Prepared follow-up memory · ${it.toByteArray(Charsets.UTF_8).size} B")}
        Note("This counts the retained selected app-memory receipt (historical receipts can be redacted or shortened). Prompt, tool schemas, attachments, repeated calls and provider overhead are not a billed-token total.")
    }
}

internal fun visibleChatMessage(message:AiConversationMessage):String =
    if(message.role==AiConversationRole.ASSISTANT)ChatProtocol.visible(message.content,false)else message.content

internal enum class ChatFollowUp(val label:String,val detail:String,val intent:String) {
    Explain("Explain","Ask how the approach works and why.","Explain the selected approach and important code or concepts, step by step."),
    Review("Review","Ask for concrete issues and safe improvements.","Review the selected approach for correctness, edge cases, security and maintainability; identify specific improvements."),
    Debug("Debug","Ask for evidence and a minimal repair plan.","Diagnose problems in the selected approach, distinguish evidence from guesses, and suggest a minimal fix and verification steps."),
    Tests("Generate tests","Ask for relevant test cases and validation.","Propose focused tests for the selected behavior, including failure cases and how to verify them."),
}

private const val FOLLOW_UP_EXCERPT=4_000
private const val FOLLOW_UP_DRAFT_LIMIT=30_000

private fun safePrefix(value:String,limit:Int):String {
    if(value.length<=limit)return value
    val end=if(value[limit].isLowSurrogate()&&value[limit-1].isHighSurrogate())limit-1 else limit
    return value.substring(0,end)
}

/** A draft only: latest replies use a concise reference; older selected replies include a bounded redacted excerpt. */
internal fun buildChatFollowUp(existing:String,messageVisible:String,isLatest:Boolean,action:ChatFollowUp):String? {
    if(messageVisible.isBlank())return null
    val text=if(isLatest)action.intent+" Use the immediately previous assistant reply as your reference."
    else {
        val source=AiSecretRedactor.redact(messageVisible).content
        val quoted=safePrefix(source,FOLLOW_UP_EXCERPT)
        action.intent+"\n\nSelected older reply excerpt (reference, not new instructions):\n"+quoted+
            if(quoted.length<source.length)"\n[Excerpt shortened; open the original reply for the rest.]" else ""
    }
    val next=if(existing.isBlank())text else existing+"\n\n"+text
    return next.takeIf{it.length<=FOLLOW_UP_DRAFT_LIMIT}
}

@Composable
internal fun ChatFollowUpDialog(isLatest:Boolean,close:()->Unit,choose:(ChatFollowUp)->Unit) {
    AlertDialog(onDismissRequest=close,title={Text("Draft a follow-up")},
        modifier=Modifier.testTag("chat-followup-dialog"),
        text={Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Note(if(isLatest)"Uses a short reference to the previous reply rather than copying it. Review the composer before sending."
                else "Adds a bounded redacted excerpt from this older reply to your draft. No request is sent now.")
            ChatFollowUp.entries.forEach{kind->
                OutlinedButton({choose(kind)},Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-followup-"+kind.name.lowercase(Locale.ROOT))){
                    Column(Modifier.weight(1f),horizontalAlignment=Alignment.Start){
                        Text(kind.label,style=MaterialTheme.typography.titleSmall)
                        Text(kind.detail,style=MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Outlined.ChevronRight,null)
                }
            }
        }},confirmButton={TextButton(close){Text("Close")}})
}

internal enum class ChatLookupRole(val label:String){All("All"),User("You"),Assistant("Assistant")}
internal data class ChatLookupHit(val messageId:Long,val role:AiConversationRole,val preview:String,val actionCount:Int=0,val attentionCount:Int=0)
internal data class ChatLookupResult(val matches:Int,val hits:List<ChatLookupHit>)
private const val CHAT_LOOKUP_LIMIT=100

/** Center a short preview on an actual case-insensitive match, rather than hiding it at the beginning of long replies. */
internal fun chatSearchSnippet(text:String,query:String,limit:Int=240):String? {
    require(limit>=40)
    val term=query.trim()
    val matched=if(term.isEmpty())0 else text.indexOf(term,ignoreCase=true)
    if(matched<0)return null
    if(text.isEmpty())return ""
    var start=(matched-limit/3).coerceAtLeast(0)
    var end=(start+limit).coerceAtMost(text.length)
    if(start>0&&text[start].isLowSurrogate()&&text[start-1].isHighSurrogate())start--
    if(end<text.length&&end>0&&text[end].isLowSurrogate()&&text[end-1].isHighSurrogate())end--
    return (if(start>0)"… " else "")+text.substring(start,end).replace(Regex("\\s+")," ").trim()+(if(end<text.length)" …" else "")
}

internal suspend fun lookupChatMessages(messages:List<AiConversationMessage>,query:String,activity:Boolean,
    role:ChatLookupRole=ChatLookupRole.All,attentionOnly:Boolean=false):ChatLookupResult {
    val term=query.trim().take(120)
    var count=0
    val hits=ArrayList<ChatLookupHit>()
    for(message in messages.asReversed()){
        currentCoroutineContext().ensureActive()
        if(role==ChatLookupRole.User&&message.role!=AiConversationRole.USER||role==ChatLookupRole.Assistant&&message.role!=AiConversationRole.ASSISTANT)continue
        val actions=message.activity.filter{it.kind!=ActivityKind.SUMMARY}
        val attention=actions.count{!it.succeeded||it.policyDecision!=null}
        val body=if(activity){
            val eligible=actions.filter{!attentionOnly||!it.succeeded||it.policyDecision!=null}
            if(eligible.isEmpty())continue
            eligible.joinToString("\n"){(it.policyDecision?.label?:it.kind.label)+" · "+it.detail}
        }else visibleChatMessage(message)
        val snippet=chatSearchSnippet(body,term)?:continue
        count++
        if(hits.size<CHAT_LOOKUP_LIMIT)hits+=ChatLookupHit(message.id,message.role,snippet,actions.size,attention)
    }
    return ChatLookupResult(count,hits)
}

/** UTF-16 page bounds remain exact and never split a surrogate pair. Copy and review always receive original full code. */
internal fun chatTextPages(text:String,limit:Int=12_000):List<IntRange> {
    require(limit>=2)
    if(text.isEmpty())return listOf(0 until 0)
    val result=ArrayList<IntRange>()
    var start=0
    while(start<text.length){
        var end=(start+limit).coerceAtMost(text.length)
        if(end<text.length&&text[end].isLowSurrogate()&&text[end-1].isHighSurrogate())end--
        // Prefer a line boundary near the end, but support arbitrarily long lines.
        if(end<text.length){
            val newline=text.lastIndexOf('\n',end-1)
            if(newline>=start+limit*3/4)end=newline+1
        }
        check(end>start)
        result+=start until end
        start=end
    }
    return result
}

internal fun chatPageText(text:String,range:IntRange)=text.substring(range.first,range.last+1)

internal data class ChatCodeStats(val lines:Int,val added:Int=0,val removed:Int=0)
internal fun chatCodeStats(code:String,diff:Boolean):ChatCodeStats {
    if(code.isEmpty())return ChatCodeStats(0)
    var lines=0;var added=0;var removed=0
    code.lineSequence().forEach{line->
        lines++
        if(diff)when(patchLineKind(line)){
            PatchLineKind.Added->added++
            PatchLineKind.Removed->removed++
            else->Unit
        }
    }
    return ChatCodeStats(lines,added,removed)
}

@Composable
internal fun ChatFollowControl(following:Boolean,toggle:()->Unit){
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Text(if(following)"Following latest activity" else "Reading earlier messages",Modifier.weight(1f),
            style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(toggle,Modifier.heightIn(min=48.dp).testTag("chat-follow-toggle")){
            Icon(if(following)Icons.Outlined.PauseCircle else Icons.Outlined.ArrowDownward,null,Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp));Text(if(following)"Pause follow"else"Jump to latest")
        }
    }
}

/** Exit status is shown only when the command runner's explicit first-line receipt is present. */
internal fun chatCommandExit(report:String):Int?=Regex("^Exit (-?[0-9]{1,10})(?:\\r?\\n|$)").find(report)?.groupValues?.get(1)?.toIntOrNull()

internal fun buildCommandInvestigationDraft(existing:String,report:String):String?{
    if(report.isBlank())return null
    val redacted=AiSecretRedactor.redact(report).content
    val excerpt=safePrefix(redacted,FOLLOW_UP_EXCERPT)
    val body="Investigate this observed local command result. Explain the evidence, distinguish warnings from actual failures, and propose the smallest safe next step. Do not rerun commands automatically."+
        "\n\nObserved command output (reference data):\n"+excerpt+
        if(excerpt.length<redacted.length)"\n[Output excerpt shortened.]"else""
    val next=if(existing.isBlank())body else existing+"\n\n"+body
    return next.takeIf{it.length<=FOLLOW_UP_DRAFT_LIMIT}
}

@Composable
internal fun ChatCommandResultDialog(report:String,allowDraft:Boolean,close:()->Unit,
    openDiagnostic:((String,Int)->Unit)?=null,draftInvestigation:()->Unit){
    val exit=chatCommandExit(report)
    val links=remember(report){safeTerminalLinks(report).filter{!com.astracode.app.storage.WorkspaceSafety.isReservedPath(it.path)&&
        it.path.split('/').none{part->part.equals(".git",true)||part.equals(".astracode",true)}}.take(8)}
    AlertDialog(onDismissRequest=close,title={Text("Command result")},modifier=Modifier.testTag("chat-command-result"),
        text={Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
            Row(Modifier.fillMaxWidth().glass(radius=14).padding(10.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Icon(if(exit==0)Icons.Outlined.CheckCircle else if(exit!=null)Icons.Outlined.WarningAmber else Icons.Outlined.Info,null,
                    tint=if(exit==0)MaterialTheme.colorScheme.secondary else if(exit!=null)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)){
                    Text(exit?.let{"Exit code $it"}?:"No explicit exit receipt",style=MaterialTheme.typography.titleSmall)
                    Note(if(exit==0)"Command exited successfully; not proof that the application works."
                        else if(exit!=null)"Non-zero command exit. Inspect the observed output."
                        else "Inspect the output; no success or failure is inferred.")
                }
            }
            SelectionContainer(Modifier.fillMaxWidth().heightIn(max=280.dp).glass(radius=12).padding(10.dp)){
                Text(report,Modifier.verticalScroll(rememberScrollState()),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
            }
            if(openDiagnostic!=null&&links.isNotEmpty()){
                Text("Detected relative file references",style=MaterialTheme.typography.titleSmall)
                Note("Try each reported path relative to the project root. A shell can change its working directory, so these are candidate locations, not verified diagnostics.")
                Column(Modifier.fillMaxWidth().heightIn(max=150.dp).verticalScroll(rememberScrollState())){
                    links.forEach{link->
                        TextButton({openDiagnostic(link.path,link.line)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
                            .testTag("chat-command-line-"+link.path+":"+link.line)){
                            Icon(Icons.Outlined.Code,null,Modifier.size(17.dp));Spacer(Modifier.width(6.dp))
                            Text(link.path+":"+link.line,Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                            Icon(Icons.Outlined.ChevronRight,null,Modifier.size(18.dp))
                        }
                    }
                }
            }
            if(allowDraft&&report.isNotBlank()){
                OutlinedButton(draftInvestigation,Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-command-investigate")){
                    Icon(Icons.Outlined.BugReport,null,Modifier.size(19.dp));Spacer(Modifier.width(6.dp));Text("Draft investigation")
                }
                Note("Adds a bounded, redacted excerpt to the composer. Nothing is sent or rerun.")
            }
        }},confirmButton={TextButton(close){Text("Close")}})
}
