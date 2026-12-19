package com.astracode.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.ActivityKind.*
import com.astracode.connectors.MessageActivity
import com.astracode.ui.theme.*

private val fileActions = setOf(READ, CREATED, EDITED, REMOVED, OUTLINE, PROPOSED)

@Composable
internal fun WorkTimeline(entries: List<MessageActivity>) {
    if (entries.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(true) }
    var detail by rememberSaveable { mutableIntStateOf(-1) }
    val tasks = entries.filter { it.kind == TASK }
    val summaries = entries.count { it.kind == SUMMARY }
    val actions = entries.size - summaries - tasks.size
    val files = entries.filter { it.kind in fileActions }.distinctBy {
        if (it.kind == PROPOSED) it.detail.substringAfter(" · ") else it.detail
    }
    val counts = listOf(actions to "action", tasks.size to "task", summaries to "summary")
        .filter { it.first > 0 }.joinToString(" · ") { (n,label) ->
            "$n " + if (n == 1) label else if (label == "summary") "summaries" else label + "s"
        }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth().glass().clickable { expanded = !expanded }.testTag("work-timeline").padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val ok = entries.all { it.succeeded }
            Icon(if (ok) Icons.Outlined.DoneAll else Icons.Outlined.Info,null,tint = if (ok) Mint else Lilac)
            Column(Modifier.weight(1f)) {
                Text(counts,fontSize = 13.sp,fontWeight = FontWeight.SemiBold)
                val last = entries.last()
                Text(last.kind.label + " · " + last.detail,maxLines = 1,overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, "Activity details")
        }
        if (expanded) {
            if (tasks.isNotEmpty()) {
                val completed = tasks.count { it.succeeded }
                Text("Agent tasks  $completed/${tasks.size}", style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = { completed.toFloat() / tasks.size }, modifier = Modifier.fillMaxWidth(),
                    color = Iris, trackColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            }
            entries.forEachIndexed { i, entry ->
                val kind: ActivityKind = entry.kind
                val icon = when (kind) {
                    SUMMARY -> Icons.Outlined.Lightbulb
                    TASK -> Icons.Outlined.CheckCircle
                    READ, OUTLINE -> Icons.Outlined.Description
                    SEARCH -> Icons.Outlined.Search
                    LIST -> Icons.Outlined.Folder
                    COMMAND -> Icons.Outlined.Terminal
                    CREATED -> Icons.Outlined.NoteAdd
                    EDITED -> Icons.Outlined.Edit
                    REMOVED -> Icons.Outlined.DeleteOutline
                    PROPOSED -> Icons.Outlined.Difference
                    else -> Icons.Outlined.Code
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).clickable { detail = if (detail == i) -1 else i }
                    .testTag("action-$i").padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (detail == i) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,null,Modifier.size(15.dp))
                    Icon(if (entry.succeeded) icon else Icons.Outlined.ErrorOutline,null,Modifier.size(16.dp),
                        if (!entry.succeeded) MaterialTheme.colorScheme.error else when(kind) {
                            SUMMARY, READ, SEARCH, OUTLINE -> Aurora
                            PROPOSED -> Lilac
                            else -> Mint
                        })
                    val label = kind.label + if (entry.succeeded) "" else " · incomplete"
                    if (detail == i || !entry.succeeded) {
                        Column(Modifier.weight(1f)) {
                            Text(label,fontWeight = FontWeight.SemiBold,style = MaterialTheme.typography.labelMedium)
                            Text(entry.detail,style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Text(label,fontWeight = FontWeight.SemiBold,style = MaterialTheme.typography.labelMedium)
                        Text(entry.detail,Modifier.weight(1f),style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,maxLines = 1,overflow = TextOverflow.Ellipsis)
                    }
                    entry.elapsedMs?.let { Text("$it ms",style = MaterialTheme.typography.labelSmall, color = Lilac) }
                }
            }
            if (files.isNotEmpty()) {
                var showFiles by rememberSaveable { mutableStateOf(true) }
                Row(Modifier.fillMaxWidth().glass().clickable { showFiles = !showFiles }.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.FolderOpen,null,Modifier.size(18.dp),Lilac)
                    Text("Files (${files.size})",Modifier.weight(1f),style = MaterialTheme.typography.labelLarge)
                    Icon(if (showFiles) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,"File details",Modifier.size(18.dp))
                }
                if (showFiles) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    files.forEach { entry ->
                        val index = entries.indexOf(entry)
                        Column(Modifier.widthIn(min = 90.dp,max = 164.dp).glass().clickable { detail = index }.padding(8.dp)) {
                            Icon(Icons.Outlined.Code,null,Modifier.size(21.dp),Aurora)
                            Text(entry.detail.substringAfterLast('/'),maxLines = 1,overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
