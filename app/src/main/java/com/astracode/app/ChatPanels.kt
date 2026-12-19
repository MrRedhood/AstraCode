package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.astracode.connectors.*
import com.astracode.ui.theme.*

internal fun Modifier.chatPane(radius: Int = 10, active: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    return clip(shape).background(Brush.verticalGradient(if (active)
        listOf(Color(0xFF4B2B73), Color(0xFF24173F)) else
        listOf(Color(0xFF1B192E), Color(0xFF0E0D1B))))
        .border(0.8.dp, Brush.linearGradient(listOf(if (active) Color(0xFFDA9DFF) else Color(0xFF88669B),
            Color(0xFF37304F), Color(0xFF59466E))), shape)
}

@Composable
internal fun ChatBar(
    provider: String, model: String, count: Int, enabled: Boolean, active: Boolean, notices: Boolean,
    history: () -> Unit, search: () -> Unit, inbox: () -> Unit, connection: () -> Unit,
    settings: () -> Unit, close: () -> Unit, providers: () -> Unit, models: () -> Unit,
    tools: () -> Unit, skills: () -> Unit, team: () -> Unit, newChat: () -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 7.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(history, enabled = enabled, modifier = Modifier.size(40.dp)) { Icon(Icons.Outlined.Menu, "History", Modifier.size(21.dp)) }
            Row(Modifier.weight(1f).clickable(onClick = close).height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                AstraMark(Modifier.size(28.dp))
                Text("AstraCode", Modifier.padding(start = 5.dp).weight(1f, false), fontWeight = FontWeight.Bold,
                    fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Beta", Modifier.padding(start = 5.dp).background(Color(0xFF462671), CircleShape)
                    .padding(horizontal = 6.dp, vertical = 2.dp), color = Color(0xFFE8CAFF), fontSize = 10.sp, lineHeight = 12.sp)
            }
            IconButton(search, Modifier.size(36.dp)) { Icon(Icons.Outlined.Search, "Search messages", Modifier.size(20.dp)) }
            IconButton(inbox, Modifier.size(36.dp)) {
                Box {
                    Icon(Icons.Outlined.Notifications, "Chat activity", Modifier.size(20.dp))
                    if (notices) Box(Modifier.align(Alignment.TopEnd).size(6.dp).background(Color(0xFFFF6498), CircleShape))
                }
            }
            Box {
                IconButton({ more = true }, Modifier.size(34.dp)) { Icon(Icons.Outlined.MoreVert, "Chat menu", Modifier.size(19.dp)) }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem({ Text("New chat") }, { more = false; newChat() }, enabled = enabled)
                    DropdownMenuItem({ Text("Provider connection") }, { more = false; connection() }, enabled = enabled)
                    DropdownMenuItem({ Text("AI settings") }, { more = false; settings() }, enabled = enabled)
                    DropdownMenuItem({ Text("Close AI chat") }, { more = false; close() })
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 5.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            @Composable fun choice(tag: String, label: String, description: String, click: () -> Unit) {
                Row(Modifier.weight(1f).chatPane().testTag(tag).clickable(enabled = enabled, onClick = click)
                    .heightIn(min = 35.dp).padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Outlined.ExpandMore, description, Modifier.size(15.dp))
                }
            }
            choice("chat-active-provider", provider, "Switch provider", providers)
            choice("chat-active-model", model, "Models", models)
            IconButton(tools, Modifier.size(36.dp).chatPane(active = active), enabled = enabled) {
                Icon(Icons.Outlined.AutoAwesome, "Chat tools", Modifier.size(18.dp))
            }
            IconButton(skills, Modifier.size(36.dp).chatPane(), enabled = enabled) {
                Icon(Icons.Outlined.Layers, "Select skills", Modifier.size(18.dp))
            }
            Row(Modifier.height(36.dp).chatPane(active = count > 0).clickable(enabled = enabled, onClick = team)
                .padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Group, "Compare answers", Modifier.size(17.dp))
                if (count > 0) Text(" $count", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun Foldout(title: String, icon: ImageVector, tag: String, caption: String = "", initial: Boolean = true,
    body: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(initial) }
    Column(Modifier.fillMaxWidth().chatPane(8)) {
        Row(Modifier.fillMaxWidth().testTag(tag).clickable { expanded = !expanded }
            .background(Brush.horizontalGradient(listOf(Color(0xFF302344),Color(0xFF1F1D33))))
            .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = Color(0xFFE0C3FF))
            Text(title, Modifier.weight(1f).padding(start = 8.dp), fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold)
            if (caption.isNotEmpty()) Text(caption, fontSize = 11.sp, color = Color(0xFFCCC4DC))
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                if (expanded) "Collapse" else "Expand", Modifier.size(18.dp))
        }
        if (expanded) body()
    }
}

@Composable
internal fun ChatTrace(events: List<MessageActivity>, files: Boolean = false) {
    val changes = events.filter { it.succeeded && it.kind in setOf(ActivityKind.CREATED,ActivityKind.EDITED,ActivityKind.REMOVED) }
        .distinctBy { it.detail }
    if (files) {
        if (changes.isNotEmpty()) Foldout("Files Changed (${changes.size})",Icons.Outlined.Layers,"chat-changes",initial = false) {
            changes.forEach { Text(it.detail, Modifier.padding(horizontal = 12.dp,vertical = 5.dp),fontSize = 12.sp) }
        }
        return
    }
    val summaries = events.filter { it.kind == ActivityKind.SUMMARY }
    val actions = events.filter { it.kind != ActivityKind.SUMMARY }
    if (summaries.isNotEmpty()) Foldout("AI Thoughts",Icons.Outlined.Psychology,"chat-thoughts","Summary ") {
        summaries.forEach { item ->
            Text(item.detail, Modifier.padding(horizontal = 13.dp, vertical = 6.dp), fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
    if (actions.isNotEmpty()) Foldout("Actions",Icons.Outlined.Bolt,"work-timeline",
        if (actions.size == 1) "1 action " else "${actions.size} actions ") {
        actions.forEachIndexed { index, item ->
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
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.width(8.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(Color(0xFF775399)))
                    Box(Modifier.size(6.dp).background(Color(0xFFC488FC),CircleShape))
                }
                Icon(icon, null, Modifier.size(15.dp))
                Text(if (item.succeeded) label else "Failed", fontSize = 11.sp, lineHeight = 15.sp,
                    color = when {
                        !item.succeeded -> Color(0xFFFF939D)
                        item.kind == ActivityKind.CREATED -> Mint
                        item.kind == ActivityKind.EDITED -> Color(0xFF60DEEA)
                        else -> Lilac
                    })
                Text(item.detail, Modifier.weight(1f).padding(vertical = 5.dp),fontSize = 11.sp, lineHeight = 15.sp)
            }
            if (index != actions.lastIndex) HorizontalDivider(Modifier.padding(start = 34.dp,end = 10.dp),0.5.dp,Color(0xFF353148))
        }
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
        }, confirmButton = { TextButton(close) { Text("Close") } })
}

@Composable
internal fun ToolSettings(options: List<ChatTool>, selected: Set<ChatTool>, save: (Set<ChatTool>) -> Unit, close: () -> Unit, permissions: () -> Unit) {
    var pending by remember { mutableStateOf(selected) }
    AlertDialog(onDismissRequest = close, title = { Text("Chat tools") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Note("Text models can request up to three steps per reply. Review each action and its result before sharing. Turn everything off for plain chat.")
            TextButton(permissions) { Text("Command permissions") }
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
