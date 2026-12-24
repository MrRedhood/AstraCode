package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.astracode.connectors.*
import com.astracode.ui.theme.*

internal fun Modifier.chatPane(radius: Int = 10, active: Boolean = false): Modifier =
    glass(active=active, radius=radius)

@Composable
internal fun ChatBar(
    provider: String, model: String, enabled: Boolean, notices: Boolean,
    history: () -> Unit, search: () -> Unit, inbox: () -> Unit, connection: () -> Unit,
    settings: () -> Unit, browser: () -> Unit, close: () -> Unit, providers: () -> Unit, models: () -> Unit,
    newChat: () -> Unit,
    actions: () -> Unit = {},
    design: ScreenDesign = ScreenDesign(DesignScreen.Chat),
    onDesignShortcut:((String)->Unit)?=null,
) {
    var more by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=5.dp).glass(radius=22).padding(horizontal=5.dp,vertical=4.dp).heightIn(min = 74.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(history, enabled = enabled) { Icon(Icons.Outlined.Menu, "History") }
        Column(Modifier.weight(1f).glass(radius=14).padding(horizontal=8.dp,vertical=2.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-active-model").clickable(enabled = enabled, onClick = models)
                .padding(vertical = 2.dp),verticalAlignment = Alignment.CenterVertically) {
                AstraMotionContent(model,Modifier.weight(1f,false),label="Selected model") { name ->
                    Text(name,fontSize = 15.sp, lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Outlined.ExpandMore, "Models", Modifier.size(18.dp))
            }
            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-active-provider").clickable(enabled = enabled, onClick = providers)
                .padding(vertical = 2.dp),verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.secondary,CircleShape))
                Text(provider,Modifier.weight(1f,false).padding(start=6.dp),color = MaterialTheme.colorScheme.secondary,fontSize = 12.sp,lineHeight = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Outlined.ExpandMore,"Switch provider",Modifier.size(14.dp),tint = MaterialTheme.colorScheme.secondary)
            }
        }
        IconButton(newChat, enabled = enabled) { Icon(Icons.Outlined.Edit,"New chat",Modifier.size(21.dp)) }
        Box {
            IconButton({ more = true }) { Icon(Icons.Outlined.MoreVert, "Chat menu") }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem({ Text("AI actions") }, { more = false; actions() }, enabled = enabled,
                    modifier = Modifier.testTag("chat-menu-actions"))
                design.visibleOrder.forEach { id ->
                    val action = when (id) {
                        "search" -> search
                        "activity" -> inbox
                        "connection" -> connection
                        "settings" -> settings
                        "browser" -> browser
                        "new_chat" -> newChat
                        "close" -> close
                        else -> ({onDesignShortcut?.invoke(id);Unit})
                    }
                    DropdownMenuItem({ Text(design.label(id) + if (notices && id == "activity") " •" else "") },
                        { more = false; action() }, enabled = if(id in design.screen.addedInV3)enabled && onDesignShortcut!=null else enabled || id in setOf("search", "activity", "close"),
                        modifier = Modifier.testTag("design-chat-action-" + id))
                }
            }
        }
    }
}

@Composable
private fun Foldout(title: String, icon: ImageVector, tag: String, caption: String = "", initial: Boolean = true,
    body: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(initial) }
    Column(Modifier.fillMaxWidth().chatPane(14)) {
        Row(Modifier.fillMaxWidth().testTag(tag).semantics{stateDescription=if(expanded)"Expanded" else "Collapsed"}.clickable { expanded = !expanded }
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).heightIn(min=44.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
            Text(title, Modifier.weight(1f).padding(start = 8.dp), fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold)
            if (caption.isNotEmpty()) Text(caption, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                if (expanded) "Collapse" else "Expand", Modifier.size(18.dp))
        }
        if (expanded) body()
    }
}

@Composable
internal fun ChatTrace(events: List<MessageActivity>, files: Boolean = false, openFile: ((String) -> Unit)? = null, live: Boolean = false) {
    if (files) {
        val changes = remember(events) {
            val latest = linkedMapOf<String, MessageActivity>()
            for (event in events) {
                if (!event.succeeded) continue
                if (event.kind == ActivityKind.MOVED) event.previousPath?.let { latest.remove(it) }
                when (event.kind) {
                    ActivityKind.CREATED, ActivityKind.EDITED, ActivityKind.REMOVED, ActivityKind.MOVED,
                    ActivityKind.DELETED -> latest[event.detail] = event
                    else -> Unit
                }
            }
            latest.values.toList()
        }
        if (changes.isNotEmpty()) Foldout("Files changed (${changes.size})",Icons.Outlined.Layers,"chat-changes",initial = false) {
            var limit by rememberSaveable { mutableIntStateOf(30) }
            changes.take(limit).forEachIndexed { index, item ->
                val available = item.kind != ActivityKind.REMOVED && item.kind != ActivityKind.DELETED
                Row(Modifier.fillMaxWidth().testTag("chat-changed-file-$index")
                    .clickable(enabled = available && openFile != null, onClickLabel = "Open changed file") {
                        openFile?.invoke(item.detail)
                    }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.detail, fontSize = 13.sp)
                        Text(item.kind.label, color = MaterialTheme.colorScheme.secondary, fontSize = 11.sp)
                    }
                    if (available && openFile != null) Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp))
                }
            }
            if (changes.size > limit) TextButton({ limit += 30 }) { Text("Show more files") }
        }
        return
    }
    val summaries = events.filter { it.kind == ActivityKind.SUMMARY }
    val actions = remember(events) { events.filter { it.kind != ActivityKind.SUMMARY } }
    if (summaries.isNotEmpty()) Foldout("AI Thoughts",Icons.Outlined.Psychology,"chat-thoughts","Summary ") {
        summaries.forEach { item ->
            Text(item.detail, Modifier.padding(horizontal = 13.dp, vertical = 6.dp), fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
    if (actions.isNotEmpty()) Foldout(if (live) "Live actions" else "Actions",Icons.Outlined.Bolt,
        if (live) "live-work-timeline" else "work-timeline",
        if (actions.size == 1) "1 action " else "${actions.size} actions ", initial = !live) {
        var limit by rememberSaveable { mutableIntStateOf(30) }
        var expandedAction by rememberSaveable { mutableIntStateOf(-1) }
        if (!live) changeEvidence(actions)?.let { evidence ->
            Note("Change evidence · ${evidence.description}")
            Note("No structured build or test result is attached to these edits. Use Develop to verify them.")
        }
        actions.take(limit).forEachIndexed { index, item ->
            val icon = when (item.kind) {
                ActivityKind.COMMAND -> Icons.Outlined.Terminal
                ActivityKind.SEARCH, ActivityKind.READ -> Icons.Outlined.Search
                ActivityKind.OTHER -> Icons.Outlined.Language
                ActivityKind.TASK -> Icons.Outlined.Group
                else -> Icons.Outlined.Description
            }
            val label = when (item.kind) {
                ActivityKind.EDITED -> "Updated"
                ActivityKind.CREATED -> "Created"
                ActivityKind.READ -> "Read"
                ActivityKind.COMMAND -> "Ran"
                ActivityKind.OTHER -> "Tool"
                else -> item.kind.label
            }
            val openDetails = expandedAction == index
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).height(IntrinsicSize.Min)
                .clickable(onClickLabel = if (openDetails) "Collapse action details" else "Expand action details") {
                    expandedAction = if (openDetails) -1 else index
                }.testTag("chat-tool-action-$index").padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.width(8.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
                    Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary,CircleShape))
                }
                Icon(icon, null, Modifier.size(15.dp))
                Text(item.policyDecision?.label ?: if (item.succeeded) label else "Failed", fontSize = 11.sp, lineHeight = 15.sp,
                    color = when {
                        item.policyDecision != null -> MaterialTheme.colorScheme.tertiary
                        !item.succeeded -> MaterialTheme.colorScheme.error
                        item.kind == ActivityKind.CREATED -> Mint
                        item.kind == ActivityKind.EDITED -> MaterialTheme.colorScheme.secondary
                        else -> Lilac
                    })
                Text(if (item.policyDecision != null) item.operationLabel.orEmpty() else item.detail,
                    Modifier.weight(1f).padding(vertical = 5.dp),
                    fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(if (openDetails) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    null, Modifier.size(16.dp))
            }
            if (openDetails) Column(Modifier.fillMaxWidth().padding(start = 34.dp, end = 10.dp, bottom = 8.dp)
                .testTag("chat-tool-detail-$index"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Note((item.operationLabel ?: item.kind.label) + " · " +
                    (item.policyDecision?.label ?: if (item.succeeded) "Reported complete" else "Failed"))
                item.elapsedMs?.let { Note("Duration · " + activityDuration(it)) }
                if (item.detail.isNotBlank() && item.policyDecision == null)
                    SelectionContainer { Text(item.detail, style = MaterialTheme.typography.bodySmall) }
                item.previousPath?.let { Note("Previous path · " + it) }
                item.changePreview?.let { diff ->
                    Note("Live change preview · not retained in conversation history")
                    SelectionContainer { Text(diff,style=MaterialTheme.typography.bodySmall) }
                }
                recordedActionPath(item)?.let { path ->
                    if (openFile != null) TextButton(onClick = { openFile(path) }) { Text("Open recorded file") }
                }
                if (item.kind == ActivityKind.COMMAND && item.policyDecision == null) Note("Raw command output is not stored in this timeline.")
            }
            if (index != actions.lastIndex) HorizontalDivider(Modifier.padding(start = 34.dp,end = 10.dp),0.5.dp,MaterialTheme.colorScheme.outlineVariant)
        }
        if (actions.size > limit) TextButton({ limit += 30 }) { Text("Show more actions") }
    }
}

@Composable
internal fun ChatLookup(messages: List<AiConversationMessage>, activity: Boolean, status: String,
    close: () -> Unit, select: (Int) -> Unit) {
    var query by remember { mutableStateOf("") }
    val hits = messages.withIndex().filter { if (activity) it.value.activity.isNotEmpty()
        else it.value.content.contains(query,true) }.reversed()
    AlertDialog(onDismissRequest = close, title = { Text(if (activity) "Chat activity" else "Search messages") },
        text = {
            Column {
                if (!activity) OutlinedTextField(query,{ query = it },singleLine = true,label = { Text("Find in chat") })
                if (activity && status.isNotEmpty()) Text(status)
                if (hits.isEmpty()) Text(if (activity) "No recorded actions yet." else "No messages found.", Modifier.padding(vertical = 16.dp))
                LazyColumn(Modifier.heightIn(max = 370.dp)) {
                    itemsIndexed(hits) { _, hit ->
                        Text(if (activity) hit.value.activity.joinToString("\n") { it.kind.label + " · " + it.detail }
                            else hit.value.content, Modifier.fillMaxWidth().clickable { select(hit.index) }.padding(vertical = 10.dp),
                            maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }, confirmButton = { TextButton(close, modifier = Modifier.testTag("chat-lookup-close")) { Text("Close") } })
}

@Composable
internal fun ToolSettings(options: List<ChatTool>, selected: Set<ChatTool>, save: (Set<ChatTool>) -> Unit, close: () -> Unit) {
    var pending by remember { mutableStateOf(selected) }
    AlertDialog(onDismissRequest = close, title = { Text("Chat tools") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Note("Up to $MAX_AGENT_STEPS requests per turn. Each local agent runs up to six steps. Model assignments can use four tools each. Disabled tools cannot be requested. Results are shared automatically.")
            options.forEach { tool ->
                Row(Modifier.fillMaxWidth().clickable { pending = if (tool in pending) pending - tool else pending + tool }
                    .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tool.label, Modifier.weight(1f))
                    Checkbox(tool in pending, null)
                }
            }
            TextButton({ pending = emptySet() }) { Text("Turn off all") }
        }
    }, confirmButton = { TextButton({ save(pending) }) { Text("Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}
