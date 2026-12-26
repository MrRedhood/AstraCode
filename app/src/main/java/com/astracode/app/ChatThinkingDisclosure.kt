package com.astracode.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.MessageActivity
import com.astracode.connectors.PublicReasoningSource

internal fun isPublicReasoningReceipt(item:MessageActivity):Boolean =
    item.kind==ActivityKind.SUMMARY&&item.succeeded&&item.policyDecision==null&&
        PublicReasoningSource.entries.any{it.label==item.operationLabel}&&item.detail.isNotBlank()

/** Keep the bounded live snapshots apart from persisted receipt evidence.
 * No invented "thoughts", and no claim about the model's hidden reasoning. */
@Composable
internal fun ChatThinkingDisclosure(actions:List<MessageActivity>,
    preview:List<AiStreamEvent.PublicReasoning> = emptyList()){
    val received=remember(actions){actions.filter(::isPublicReasoningReceipt)}
    val live=remember(preview){preview.filter{!it.completed&&it.text.isNotBlank()}.map{
        MessageActivity(ActivityKind.SUMMARY,it.text,operationLabel=it.source.label).safe()
    }.filter{it.detail.isNotBlank()}}
    if(received.isEmpty()&&live.isEmpty())return
    var expanded by rememberSaveable{mutableStateOf(false)}
    Column(Modifier.fillMaxWidth().chatPane(14).testTag("chat-thinking-disclosure"),
        verticalArrangement=Arrangement.spacedBy(3.dp)){
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-thinking-expand")
            .semantics{stateDescription=if(expanded)"Expanded" else "Collapsed"}
            .clickable(onClickLabel=if(expanded)"Collapse thinking"else"Expand thinking"){expanded=!expanded}
            .padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
            Icon(Icons.Outlined.Psychology,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.secondary)
            Column(Modifier.weight(1f)){
                Text("Thinking",style=MaterialTheme.typography.titleSmall)
                Text(if(live.isNotEmpty())"Receiving public reasoning"else"Public explanation received",
                    style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(if(expanded)Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null,Modifier.size(19.dp))
        }
        if(expanded){
            Text("Provider-shared reasoning or a concise model explanation. Not a record of actions performed.",
                Modifier.padding(horizontal=10.dp),style=MaterialTheme.typography.labelSmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            val visible=(received+live).takeLast(24)
            visible.forEachIndexed{index,item->
                Column(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=4.dp)
                    .testTag("chat-thinking-part-$index"),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    Text(item.operationLabel.orEmpty(),style=MaterialTheme.typography.labelMedium,
                        color=MaterialTheme.colorScheme.secondary)
                    // Plain selectable text: no markdown command, tool or
                    // question parser is invoked on a provider reasoning field.
                    SelectionContainer{Text(item.detail,style=MaterialTheme.typography.bodySmall)}
                }
            }
            if(received.size+live.size>visible.size)Text("Showing the latest public reasoning excerpts.",
                Modifier.padding(horizontal=10.dp),style=MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(6.dp))
        }
    }
}
