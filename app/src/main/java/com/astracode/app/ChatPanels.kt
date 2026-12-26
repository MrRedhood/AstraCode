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
import androidx.compose.ui.composed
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Chat uses quieter inset surfaces than the general workbench. The active
 * route and the user's messages use the real theme's selected container. */
internal fun Modifier.chatPane(radius: Int = 10, active: Boolean = false): Modifier = composed {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(when(LocalAstraExperience.current.shape) {
        ExperienceShape.STANDARD -> radius.coerceAtLeast(0)
        ExperienceShape.SHARP -> minOf(3, radius.coerceAtLeast(0))
        ExperienceShape.ROUND -> minOf(28, radius.coerceAtLeast(0) * 2)
    }.dp)
    this.clip(shape)
        .background(if(active) scheme.primaryContainer else scheme.surfaceContainerLow)
        .border(1.dp, if(active) scheme.primary.copy(alpha=.58f) else scheme.outlineVariant, shape)
}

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
    @Composable fun modelTile(modifier:Modifier, compact:Boolean=false) {
        Row(modifier.heightIn(min=48.dp).chatPane(12,true)
            .testTag("chat-active-model").clickable(enabled=enabled,role=androidx.compose.ui.semantics.Role.Button,onClick=models)
            .padding(horizontal=if(compact)6.dp else 8.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)){
                Text("MODEL",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
                AstraMotionContent(model,Modifier.fillMaxWidth(),label="Selected model") { name ->
                    Text(name,style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
            Icon(Icons.Outlined.ExpandMore,"Models",Modifier.size(if(compact)16.dp else 18.dp),tint=MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
    @Composable fun providerTile(modifier:Modifier,compact:Boolean=false){
        Row(modifier.heightIn(min=48.dp).chatPane(12)
            .testTag("chat-active-provider").clickable(enabled=enabled,role=androidx.compose.ui.semantics.Role.Button,onClick=providers)
            .padding(horizontal=if(compact)6.dp else 8.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text("PROVIDER",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(provider,color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.labelLarge,
                    maxLines=2,overflow=TextOverflow.Ellipsis)
            }
            Icon(Icons.Outlined.ExpandMore,"Switch provider",Modifier.size(if(compact)16.dp else 18.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    @Composable fun routeTiles(modifier:Modifier,sideBySide:Boolean=false){
        // Independent route targets, not a fake connection indicator. On regular
        // phones with room for both choices, use one row instead of two cards.
        // Narrow/large-font layouts keep their full-width stacked targets.
        if(sideBySide) Row(modifier,verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(4.dp)){
            modelTile(Modifier.weight(1.25f),compact=true)
            providerTile(Modifier.weight(1f),compact=true)
        }else Column(modifier,verticalArrangement=Arrangement.spacedBy(3.dp)){
            modelTile(Modifier.fillMaxWidth())
            providerTile(Modifier.fillMaxWidth())
        }
    }
    @Composable fun menuButton() {
        Box {
            IconButton({ more = true },modifier=Modifier.size(48.dp)) { Icon(Icons.Outlined.MoreVert, "Chat menu") }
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
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=5.dp).chatPane(20)
        .padding(horizontal=4.dp,vertical=5.dp).testTag("chat-route-bar")) {
        val fontScale=androidx.compose.ui.platform.LocalDensity.current.fontScale
        val compact=maxWidth<320.dp||fontScale>=1.5f
        val horizontalRoutes=maxWidth>=400.dp&&fontScale<=1.15f
        if(compact){
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    IconButton(history, enabled=enabled,modifier=Modifier.size(48.dp)) { Icon(Icons.Outlined.Menu,"History") }
                    Text("AI chat",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    IconButton(newChat,enabled=enabled,modifier=Modifier.size(48.dp)){Icon(Icons.Outlined.Edit,"New chat",Modifier.size(21.dp))}
                    menuButton()
                }
                routeTiles(Modifier.fillMaxWidth())
            }
        }else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            IconButton(history, enabled=enabled,modifier=Modifier.size(48.dp)){Icon(Icons.Outlined.Menu,"History")}
            routeTiles(Modifier.weight(1f),sideBySide=horizontalRoutes)
            IconButton(newChat,enabled=enabled,modifier=Modifier.size(48.dp)){Icon(Icons.Outlined.Edit,"New chat",Modifier.size(21.dp))}
            menuButton()
        }
    }
}

@Composable
private fun Foldout(title: String, icon: ImageVector, tag: String, caption: String = "", initial: Boolean = true,
    summary: String = "", body: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(initial) }
    Column(Modifier.fillMaxWidth().chatPane(14)) {
        Row(Modifier.fillMaxWidth().testTag(tag).semantics{stateDescription=if(expanded)"Expanded" else "Collapsed"}.clickable { expanded = !expanded }
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).heightIn(min=48.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
            Text(title, Modifier.weight(1f).padding(start = 8.dp), fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold)
            if (caption.isNotEmpty()) Text(caption, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                if (expanded) "Collapse" else "Expand", Modifier.size(18.dp))
        }
        if(summary.isNotBlank())Text(summary,Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=7.dp)
            .testTag("$tag-summary"),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.secondary)
        if (expanded) body()
    }
}

@Composable
internal fun ChatTrace(events: List<MessageActivity>, files: Boolean = false, openFile: ((String) -> Unit)? = null, live: Boolean = false) {
    if (files) {
        val changes = remember(events) {
            val latest = linkedMapOf<String, MessageActivity>()
            for (event in events) {
                if (!event.succeeded || event.policyDecision != null) continue
                if (event.kind == ActivityKind.MOVED) event.previousPath?.let { latest.remove(it) }
                when (event.kind) {
                    ActivityKind.CREATED, ActivityKind.EDITED, ActivityKind.REMOVED, ActivityKind.MOVED,
                    ActivityKind.DELETED -> latest[event.detail] = event
                    else -> Unit
                }
            }
            latest.values.toList()
        }
        if (changes.isNotEmpty()) Foldout("Files changed (${changes.size})",Icons.Outlined.Layers,"chat-changes",initial = false,
            summary=verifiedActionSummary(changes)) {
            var limit by rememberSaveable { mutableIntStateOf(30) }
            changes.take(limit).forEachIndexed { index, item ->
                val safePath = recordedActionPath(item)
                val available = safePath != null && openFile != null
                Row(Modifier.fillMaxWidth().testTag("chat-changed-file-$index")
                    .clickable(enabled = available, onClickLabel = "Open changed file") {
                        safePath?.let { openFile?.invoke(it) }
                    }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.detail, fontSize = 13.sp)
                        Text(recordedActionLabel(item), color = MaterialTheme.colorScheme.secondary, fontSize = 11.sp)
                    }
                    if (available) Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp))
                }
            }
            if (changes.size > limit) TextButton({ limit += 30 }) { Text("Show more files") }
        }
        return
    }
    val summaries = remember(events) { events.filter { it.kind == ActivityKind.SUMMARY && !isPublicReasoningReceipt(it) } }
    val actions = remember(events) { events.filter { it.kind != ActivityKind.SUMMARY } }
    if (summaries.isNotEmpty()) Foldout("Activity notes",Icons.Outlined.Psychology,"chat-thoughts","Summary ") {
        summaries.forEach { item ->
            Text(item.detail, Modifier.padding(horizontal = 13.dp, vertical = 6.dp), fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
    if (actions.isNotEmpty()) Foldout(if (live) "Live actions" else "Actions",Icons.Outlined.Bolt,
        if (live) "live-work-timeline" else "work-timeline",
        if (actions.size == 1) "1 action " else "${actions.size} actions ", initial = !live,
        summary=verifiedActionSummary(actions)) {
        var limit by rememberSaveable { mutableIntStateOf(30) }
        var expandedAction by rememberSaveable { mutableIntStateOf(-1) }
        var attentionOnly by rememberSaveable { mutableStateOf(false) }
        val attention = actions.count { !it.succeeded || it.policyDecision != null }
        if (attention > 0) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                FilterChip(!attentionOnly,{attentionOnly=false;expandedAction=-1;limit=30},{Text("All actions")},modifier=Modifier.testTag("chat-actions-all"))
                FilterChip(attentionOnly,{attentionOnly=true;expandedAction=-1;limit=30},{Text("Needs attention ($attention)")},modifier=Modifier.testTag("chat-actions-attention"))
            }
        }
        val visibleActions = actions.withIndex().filter { !attentionOnly || !it.value.succeeded || it.value.policyDecision != null }
        if (!live) changeEvidence(actions)?.let { evidence ->
            Note("Change evidence · ${evidence.description}")
            Note("No structured build or test result is attached to these edits. Run a build or tests to verify them.")
        }
        visibleActions.take(limit).forEachIndexed { position, indexed ->
            val index = indexed.index
            val item = indexed.value
            val icon = when (item.kind) {
                ActivityKind.COMMAND -> Icons.Outlined.Terminal
                ActivityKind.LIST -> Icons.Outlined.Folder
                ActivityKind.CREATED -> Icons.Outlined.NoteAdd
                ActivityKind.EDITED -> Icons.Outlined.Edit
                ActivityKind.REMOVED, ActivityKind.DELETED -> Icons.Outlined.DeleteOutline
                ActivityKind.MOVED -> Icons.Outlined.ArrowForward
                ActivityKind.SEARCH, ActivityKind.READ -> Icons.Outlined.Search
                ActivityKind.OTHER -> Icons.Outlined.Language
                ActivityKind.TASK -> Icons.Outlined.Group
                else -> Icons.Outlined.Description
            }
            val label = recordedActionLabel(item)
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
                Column(Modifier.weight(1f).padding(vertical=5.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    Text(item.policyDecision?.label ?: if(item.succeeded)label else "Failed · ${item.operationLabel ?: item.kind.label}",
                        style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,
                        color=when{
                            item.policyDecision!=null->MaterialTheme.colorScheme.tertiary
                            !item.succeeded->MaterialTheme.colorScheme.error
                            item.kind in setOf(ActivityKind.CREATED,ActivityKind.EDITED,ActivityKind.MOVED,
                                ActivityKind.REMOVED,ActivityKind.DELETED)->MaterialTheme.colorScheme.secondary
                            else->MaterialTheme.colorScheme.onSurfaceVariant
                        })
                    Text(if(item.policyDecision!=null)item.operationLabel.orEmpty()else item.detail,
                        style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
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
            if (position != minOf(visibleActions.size, limit)-1) HorizontalDivider(Modifier.padding(start = 34.dp,end = 10.dp),0.5.dp,MaterialTheme.colorScheme.outlineVariant)
        }
        if (visibleActions.size > limit) TextButton({ limit += 30 }) { Text("Show more actions") }
    }
}

@Composable
internal fun ChatLookup(messages: List<AiConversationMessage>, activity: Boolean, status: String,
    close: () -> Unit, select: (Int) -> Unit) {
    var query by remember(activity) { mutableStateOf("") }
    var role by remember(activity) { mutableStateOf(ChatLookupRole.All) }
    var attentionOnly by remember(activity) { mutableStateOf(false) }
    val term=query.trim()
    var result by remember(messages,activity,term,role,attentionOnly) { mutableStateOf<ChatLookupResult?>(null) }
    LaunchedEffect(messages,activity,term,role,attentionOnly) {
        if(term.isNotEmpty())kotlinx.coroutines.delay(120)
        result=withContext(Dispatchers.Default){lookupChatMessages(messages,term,activity,role,attentionOnly)}
    }
    AlertDialog(onDismissRequest = close, title = { Text(if (activity) "Chat activity" else "Search messages") },
        text = {
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(query,{ query = it.take(120) },singleLine = true,
                    label = { Text(if(activity)"Find recorded actions" else "Find in chat") },
                    modifier=Modifier.fillMaxWidth().testTag("chat-lookup-query"),
                    leadingIcon={Icon(Icons.Outlined.Search,null)},
                    trailingIcon={if(query.isNotEmpty())IconButton({query=""}){Icon(Icons.Outlined.Close,"Clear search")}})
                if(activity){
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        FilterChip(!attentionOnly,{attentionOnly=false},{Text("All actions")})
                        FilterChip(attentionOnly,{attentionOnly=true},{Text("Needs attention")},modifier=Modifier.testTag("chat-lookup-attention"))
                    }
                }else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    ChatLookupRole.entries.forEach{choice->
                        FilterChip(role==choice,{role=choice},{Text(choice.label)},modifier=Modifier.testTag("chat-lookup-role-"+choice.name.lowercase()))
                    }
                }
                if (activity && status.isNotEmpty()) Note(status)
                val found=result
                if(found==null) Note("Searching this conversation locally…")
                else if (found.hits.isEmpty()) Text(if (activity) "No matching recorded actions." else "No messages found.", Modifier.padding(vertical = 12.dp))
                else {
                    Text(if(found.matches>found.hits.size)"Showing ${found.hits.size} of ${found.matches} matches · newest first" else "${found.matches} match"+if(found.matches==1)""else"es",
                        style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.heightIn(max = 350.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(found.hits,key={_,hit->hit.messageId}) { _, hit ->
                            Surface(onClick={
                                // Resolve the retained message ID against the current conversation order.
                                val index=messages.indexOfFirst{it.id==hit.messageId}
                                if(index>=0)select(index)
                            },shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier=Modifier.fillMaxWidth().testTag("chat-lookup-hit-"+hit.messageId)) {
                                Column(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(11.dp),
                                    verticalArrangement=Arrangement.spacedBy(4.dp)){
                                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        Icon(if(hit.role==AiConversationRole.USER)Icons.Outlined.Person else Icons.Outlined.Forum,
                                            null,Modifier.size(17.dp),tint=MaterialTheme.colorScheme.secondary)
                                        Text(if(hit.role==AiConversationRole.USER)"You"else if(hit.role==AiConversationRole.ASSISTANT)"Assistant"else"System",
                                            Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                                        if(activity)Text("${hit.actionCount} actions",style=MaterialTheme.typography.labelSmall)
                                        if(activity&&hit.attentionCount>0)Text("${hit.attentionCount} review",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.error)
                                    }
                                    Text(hit.preview,maxLines=4,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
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
