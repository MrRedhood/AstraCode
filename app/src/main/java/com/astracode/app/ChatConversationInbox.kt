package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiConversationFilter
import com.astracode.connectors.AiReviewEntry
import com.astracode.connectors.AiReviewInbox
import com.astracode.ui.theme.glass
import java.text.DateFormat
import java.util.Date

internal data class ChatLiveDraftSlot(val threadId:String?,val chars:Int,val attachments:Int,val fingerprint:String)
internal data class ChatDraftInboxEntry(
    val threadId:String?,val title:String,val liveChars:Int,val attachments:Int,
    val retainedAt:Long?,val active:Boolean,val retainedVersion:String?=null,val liveFingerprint:String?=null,
){
    val key:String get()=threadId?:"new"
}
internal data class ChatDraftInboxState(val entries:List<ChatDraftInboxEntry>,val savedUnavailable:Boolean)

/** One workspace-keyed holder keeps the primary chat composition's state slots small. */
internal class ChatInboxUiState {
    var historyFilter by mutableStateOf(AiConversationFilter.ACTIVE)
    var historyGeneration=0
    var historyMutating by mutableStateOf(false)
    var historyNotice by mutableStateOf("")
    var showDraftInbox by mutableStateOf(false)
    var draftInboxState by mutableStateOf<ChatDraftInboxState?>(null)
    var draftInboxRevision by mutableIntStateOf(0)
    var draftInboxLoading by mutableStateOf(false)
    var draftInboxMutating by mutableStateOf(false)
    var draftInboxNotice by mutableStateOf("")
    var showReviewInbox by mutableStateOf(false)
    var reviewInboxState by mutableStateOf<AiReviewInbox?>(null)
    var reviewInboxRevision by mutableIntStateOf(0)
    var reviewInboxLoading by mutableStateOf(false)
    var reviewInboxMutating by mutableStateOf(false)
    var reviewInboxNotice by mutableStateOf("")
    var pendingReviewJump by mutableStateOf<Pair<String,Long>?>(null)
}

@Composable
internal fun ChatDraftInboxDialog(
    state:ChatDraftInboxState?,busy:Boolean,notice:String,close:()->Unit,refresh:()->Unit,
    resume:(ChatDraftInboxEntry)->Unit,discard:(ChatDraftInboxEntry)->Unit,
){
    var confirm by remember { mutableStateOf<ChatDraftInboxEntry?>(null) }
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("Unsent drafts")},
        modifier=Modifier.testTag("chat-draft-inbox"),
        text={Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Note("Only this project's unsent drafts. Text already in memory is not automatically saved. If recovery is enabled, retained text is encrypted for up to seven days (24 retained slots per project); attachments remain in memory only.")
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(if(state==null)if(busy)"Reading draft slots…"else"Draft list unavailable" else "${state.entries.size} draft slots",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                TextButton(refresh,enabled=!busy,modifier=Modifier.testTag("draft-inbox-refresh")){Text("Refresh")}
            }
            if(notice.isNotBlank())Note(notice)
            if(state?.savedUnavailable==true)Note("Saved draft list could not be read. In-memory drafts are still shown.")
            if(state!=null&&state.entries.isEmpty())Note("No unsent drafts to resume.")
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(state!=null&&state.entries.isNotEmpty())LazyColumn(Modifier.heightIn(max=330.dp).testTag("chat-draft-inbox-list"),verticalArrangement=Arrangement.spacedBy(7.dp)){
                items(state.entries,key=ChatDraftInboxEntry::key){entry->
                    Column(Modifier.fillMaxWidth().glass(active=entry.active,radius=14).padding(10.dp)
                        .testTag("draft-inbox-entry-"+entry.key),verticalArrangement=Arrangement.spacedBy(5.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                            Icon(Icons.Outlined.EditNote,null,tint=MaterialTheme.colorScheme.secondary,modifier=Modifier.size(22.dp))
                            Column(Modifier.weight(1f)){
                                Text(entry.title,style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                                if(entry.active)Note("Currently open")
                            }
                        }
                        if(entry.liveChars>0)Note("${entry.liveChars} characters in memory")
                        if(entry.attachments>0)Note("${entry.attachments} attachment selections · in memory")
                        entry.retainedAt?.let{at->Note("Encrypted saved copy · "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(at)))}
                            ?: Note("No committed recovery copy listed")
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            Button({resume(entry)},enabled=!busy,modifier=Modifier.weight(1f).heightIn(min=48.dp)
                                .testTag("draft-inbox-resume-"+entry.key)){Text("Resume")}
                            OutlinedButton({confirm=entry},enabled=!busy,modifier=Modifier.weight(1f).heightIn(min=48.dp)
                                .testTag("draft-inbox-discard-"+entry.key)){Text("Discard")}
                        }
                    }
                }
            }
        }},confirmButton={TextButton(close,enabled=!busy){Text("Close")}})
    confirm?.let{entry->
        AlertDialog(onDismissRequest={confirm=null},title={Text("Discard this unsent draft?")},
            text={Text(entry.title+"\nOnly this draft text, recovery copy and its attachment selections are cleared. No source file or conversation message is deleted, and nothing is sent.")},
            confirmButton={TextButton({confirm=null;discard(entry)},enabled=!busy,modifier=Modifier.testTag("draft-inbox-confirm-discard")){Text("Discard draft")}},
            dismissButton={TextButton({confirm=null}){Text("Cancel")}})
    }
}

private enum class ReviewInboxFilter(val label:String){NeedsReview("Needs review"),Acknowledged("Acknowledged"),All("All")}

@Composable
internal fun ChatReviewInboxDialog(
    state:AiReviewInbox?,busy:Boolean,notice:String,close:()->Unit,refresh:()->Unit,
    open:(AiReviewEntry)->Unit,acknowledge:(AiReviewEntry,Boolean)->Unit,
){
    var filter by remember { mutableStateOf(ReviewInboxFilter.NeedsReview) }
    val entries=state?.entries.orEmpty()
    val visible=entries.filter{
        when(filter){
            ReviewInboxFilter.NeedsReview->!it.acknowledged
            ReviewInboxFilter.Acknowledged->it.acknowledged
            ReviewInboxFilter.All->true
        }
    }
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("Review inbox")},
        modifier=Modifier.testTag("chat-review-inbox"),
        text={Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Note("Actual recorded failed/blocked actions and interrupted replies from this project. Acknowledging means reviewed, not repaired; no operation is rerun. New evidence on a reply returns it to review.")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                ReviewInboxFilter.entries.forEach{choice->
                    val count=when(choice){
                        ReviewInboxFilter.NeedsReview->entries.count{!it.acknowledged}
                        ReviewInboxFilter.Acknowledged->entries.count{it.acknowledged}
                        ReviewInboxFilter.All->entries.size
                    }
                    FilterChip(choice==filter,{filter=choice},{Text(choice.label+" ($count)")},enabled=!busy,
                        modifier=Modifier.heightIn(min=48.dp).testTag("review-inbox-filter-"+choice.name.lowercase()))
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(if(state==null)if(busy)"Reading retained action receipts…"else"Review list unavailable" else "${visible.size} matching replies",
                    Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                TextButton(refresh,enabled=!busy,modifier=Modifier.testTag("review-inbox-refresh")){Text("Refresh")}
            }
            if(state?.clipped==true)Note("Only the newest 100 matching replies are indexed. Older messages remain in their conversations.")
            if(notice.isNotBlank())Note(notice)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(state!=null&&visible.isEmpty())Note(if(filter==ReviewInboxFilter.NeedsReview)"No unacknowledged receipts in this window."else"No matching receipts.")
            if(visible.isNotEmpty())LazyColumn(Modifier.heightIn(max=350.dp).testTag("chat-review-inbox-list"),verticalArrangement=Arrangement.spacedBy(8.dp)){
                items(visible,key=AiReviewEntry::messageId){entry->
                    Column(Modifier.fillMaxWidth().glass(radius=14).padding(10.dp).testTag("review-inbox-entry-"+entry.messageId),
                        verticalArrangement=Arrangement.spacedBy(5.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                            Icon(if(entry.acknowledged)Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,null,
                                tint=if(entry.acknowledged)MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary)
                            Column(Modifier.weight(1f)){
                                Text(entry.threadTitle,style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                                Note(if(entry.acknowledged)"Acknowledged" else "Needs review")
                            }
                        }
                        val counts=buildList{
                            if(entry.failed>0)add("${entry.failed} failed")
                            if(entry.blocked>0)add("${entry.blocked} policy receipts")
                            if(entry.interrupted)add("Interrupted response")
                        }
                        Note((if(entry.fingerprint==null)"Partial count · "else"")+counts.joinToString(" · "))
                        entry.examples.forEach{event->
                            Text((event.policyDecision?.label?:event.kind.label)+" · "+event.detail,
                                style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                        if(entry.fingerprint==null)Note("Too many retained action pages to acknowledge a complete receipt. Open the original reply.")
                        Button({open(entry)},enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
                            .testTag("review-inbox-open-"+entry.messageId)){Text("Open recorded reply")}
                        OutlinedButton({acknowledge(entry,!entry.acknowledged)},enabled=!busy&&entry.fingerprint!=null,
                            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("review-inbox-ack-"+entry.messageId)){
                            Text(if(entry.acknowledged)"Mark needs review"else"Acknowledge review")
                        }
                    }
                }
            }
        }},confirmButton={TextButton(close,enabled=!busy){Text("Close")}})
}
