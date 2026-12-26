@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.astracode.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.GridView
import com.astracode.ui.theme.*
import com.astracode.connectors.MessageActivity
import com.astracode.connectors.ActivityKind
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.AutoAwesome
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.ensureActive
import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Divider
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.astracode.connectors.AiCapabilitySupport
import com.astracode.connectors.AiConversationMessage
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiConversationThread
import com.astracode.connectors.AiConversationFilter
import com.astracode.connectors.AiOrganizedThread
import com.astracode.connectors.AiReviewEntry
import com.astracode.connectors.AiReviewInbox
import com.astracode.connectors.AiRecoveredDraftSlot
import com.astracode.connectors.AiRequestCancelledException
import com.astracode.connectors.AiPublicRefusalReply
import com.astracode.connectors.AiModelCapabilities
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.AiTokenUsage
import com.astracode.connectors.AiAgentUsage
import com.astracode.connectors.AiComparisonReply
import com.astracode.connectors.AiComparisonTestEvidence
import com.astracode.connectors.INTERRUPTED_USAGE_NOTICE
import com.astracode.connectors.AiContextReceipt
import com.astracode.connectors.WorkspaceAiAssistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale
import java.util.Calendar

private data class ChatSlashCommand(val name: String, val description: String)

private val CHAT_SLASH_COMMANDS = listOf(
    ChatSlashCommand("/mission", "Open an autonomous development mission"),
    ChatSlashCommand("/help", "Show available commands"),
    ChatSlashCommand("/new", "Start a new conversation"),
    ChatSlashCommand("/models", "Choose an AI provider and model"),
    ChatSlashCommand("/provider", "Manage provider connection"),
    ChatSlashCommand("/history", "Open conversation history"),
    ChatSlashCommand("/settings", "Open chat permissions"),
    ChatSlashCommand("/explain", "Explain code or a concept"),
    ChatSlashCommand("/review", "Review code for issues"),
    ChatSlashCommand("/fix", "Diagnose a problem and suggest a fix"),
    ChatSlashCommand("/tests", "Generate focused tests"),
)

private val CHAT_AI_COMMAND_INSTRUCTIONS = mapOf(
    "/explain" to "Explain the following code or request clearly and step by step. Define important concepts and include a concise example where useful.",
    "/review" to "Review the following code for correctness, bugs, security issues, performance, and maintainability. Rank findings by severity and give specific fixes.",
    "/fix" to "Diagnose the following problem. Identify its likely root cause, explain why it occurs, and propose the smallest safe fix with exact code where possible.",
    "/tests" to "Create focused tests for the following code or behavior. Cover normal cases, edge cases, and failure cases, and explain how to run them.",
)

// A multiline composer can receive a slash command followed directly by
// pasted code or a newline. Keep the same whitespace grammar for dispatch,
// argument expansion and the local command guard.
private fun chatSlashParts(raw: String): Pair<String,String> {
    val trimmed = raw.trim()
    val separator = trimmed.indexOfFirst { it.isWhitespace() }
    val command = if (separator < 0) trimmed else trimmed.substring(0, separator)
    val arguments = if (separator < 0) "" else trimmed.substring(separator).trim()
    return command.lowercase(Locale.ROOT) to arguments
}

private fun localChatCommandDraftError(command:String,arguments:String,hasAttachments:Boolean):String? =
    if (command in setOf("/help","/new","/models","/model","/provider","/history","/settings") &&
        (arguments.isNotBlank() || hasAttachments))
        "Use $command alone, without extra text or attachments. Your draft was kept."
    else null

internal fun expandChatSlashCommand(raw: String): String? {
    val (command, arguments) = chatSlashParts(raw)
    val instruction = CHAT_AI_COMMAND_INSTRUCTIONS[command] ?: return null
    if (arguments.isBlank()) return null
    return instruction + "\n\n" + arguments
}

/** A late disk read must never replace a new edit or cross conversations. */
internal class ChatDrafts(thread: String? = null, initial: String = "") {
    var current by mutableStateOf(thread)
        private set
    val attachments = androidx.compose.runtime.mutableStateMapOf<String?, List<ChatFile>>()
    private val touched = mutableSetOf<String?>()
    fun edited() { touched.add(current) }

    fun restore(thread: String?, recovered: String?) {
        if (current == thread && thread !in touched && !recovered.isNullOrBlank() && text.value.isEmpty()) {
            text.value = recovered
        }
    }

    private val parked = linkedMapOf<String?, String>()
    val text = mutableStateOf(initial)

    fun select(thread: String?) {
        if (thread == current) return
        if (text.value.isNotEmpty()) parked[current] = text.value else parked.remove(current)
        current = thread
        text.value = parked.remove(thread).orEmpty()
        while (parked.size > 12) {
            val oldest = parked.keys.first()
            parked.remove(oldest)
            touched.remove(oldest)
        }
    }

    fun remove(thread: String) {
        touched.remove(thread)
        parked.remove(thread)
        attachments.remove(thread)
        if (thread == current) text.value = ""
    }

    /** Private live draft metadata; no prompt or attachment data is written by listing slots. */
    fun slotSnapshot(thread:String?):Pair<String,List<ChatFile>> =
        (if(thread==current)text.value else parked[thread].orEmpty()) to attachments[thread].orEmpty().toList()

    private fun liveFingerprint(value:String,files:List<ChatFile>):String?{
        if(value.isBlank()&&files.isEmpty())return null
        // Compare draft text and selected attachment descriptors without putting
        // either content or URI text in the inbox's metadata rows.
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        fun field(text:String){
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(text.length).array())
            // Preserve exact UTF-16 units, even an incomplete surrogate in an
            // editable draft. UTF-8 replacement could conflate different text.
            val bytes=java.nio.ByteBuffer.allocate(text.length*2)
            text.forEach{bytes.putChar(it)}
            digest.update(bytes.array())
        }
        field(value);field(files.size.toString())
        for(file in files){
            field(file.uri.toString());field(file.name);field(file.mime);field(file.size?.toString()?:"unknown");field(file.kind)
        }
        return digest.digest().joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
    }
    fun slotFingerprint(thread:String?):String?=slotSnapshot(thread).let{(value,files)->liveFingerprint(value,files)}

    fun liveSlots():List<ChatLiveDraftSlot> = (parked.keys.toList()+attachments.keys.toList()+listOf(current)).distinct().mapNotNull{thread->
        val (value,files)=slotSnapshot(thread)
        liveFingerprint(value,files)?.let{ChatLiveDraftSlot(thread,value.length,files.size,it)}
    }

    fun discardSlot(thread:String?){
        touched.add(thread)
        parked.remove(thread)
        attachments.remove(thread)
        if(thread==current)text.value=""
    }

    /** An explicit saved-draft resume is allowed to restore a blank slot but never overwrite a live edit. */
    fun resumeRetained(thread:String?,recovered:String){
        if(current==thread&&text.value.isBlank()&&recovered.isNotBlank()){
            text.value=recovered;touched.add(thread)
        }
    }
}

@Composable
internal fun AiChatScreen(
    activeWorkspaceId: String,
    initialPrompt: String = "",
    assistant: WorkspaceAiAssistant,
    conversationStore: AiConversationStore,
    preferences: android.content.SharedPreferences,
    designer: AstraDesignStore? = null,
    workspaceUi: AstraWorkspaceSettings? = null,
    onExport: ((AiConversationThread) -> Unit)? = null,
    shelf: ExtensionShelf? = null,
    onManageAgents: (() -> Unit)? = null,
    draftStore: ChatDrafts? = null,
    onReviewCommand: ((AiConversationMessage, String) -> Unit)? = null,
    access: ChatAccess? = null,
    onClose: () -> Unit = {},
    onDesignShortcut:((String)->Unit)?=null,
    replySource: ChatReplySource?=null,
    homeSendRequest:HomeChatSend?=null,
    homeSendVisible:Boolean=true,
    onHomeSendConsumed:(HomeChatSend)->Unit={},
) {
    val context = LocalContext.current
    val historyFocus = LocalFocusManager.current
    val historyKeyboard = LocalSoftwareKeyboardController.current
    val designs = designer ?: remember(preferences, activeWorkspaceId) { AstraDesignStore(preferences, activeWorkspaceId) }
    val settings = workspaceUi ?: remember(preferences, activeWorkspaceId) { AstraWorkspaceSettings(preferences, activeWorkspaceId) }
    val allowDecorativeMotion=LocalAstraMotionAllowed.current
    val design = designs[DesignScreen.Chat]
    val ui = settings.options
    var showDesigner by remember(activeWorkspaceId) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()

    DisposableEffect(assistant) {
        onDispose { assistant.cancelActiveRequests() }
    }

    var route by remember(activeWorkspaceId) { mutableStateOf(ChatRoute.read(preferences)) }
    val routeDisplayBase=if(route.cli==null)preferences.getString("base_url_"+route.provider.id,"").orEmpty()else ""
    val routeDisplayRevision by rememberCredentialDisplayEpoch(assistant)
    var routeDisplaySafe by remember(route,routeDisplayBase,routeDisplayRevision){mutableStateOf<Boolean?>(if(route.model.isBlank())true else null)}
    LaunchedEffect(route,routeDisplayBase,routeDisplayRevision){
        val checkedRevision=routeDisplayRevision
        if(checkedRevision.changing)return@LaunchedEffect
        val selected=route
        val valid=selected.model.isBlank()||withContext(Dispatchers.IO){assistant.providerModelIdIsSafe(selected.provider,selected.model,routeDisplayBase)}
        if(route==selected&&assistant.modelSafetyDisplayEpoch()==checkedRevision)routeDisplaySafe=valid
    }
    val displayModelLabel=when(routeDisplaySafe){true->route.modelLabel;false->"Review model ID";null->"Checking model…"}
    val boundAccess=bindChatProjectAccess(activeWorkspaceId,access)
    val boundShelf=shelf?.takeIf{it.workspaceId==activeWorkspaceId}
    val latestAccess by rememberUpdatedState(boundAccess)
    val latestShelf by rememberUpdatedState(boundShelf)
    val latestComparisonWorkspace by rememberUpdatedState(activeWorkspaceId)
    fun currentProjectUiAccess(expected:ChatAccess?=boundAccess)=
        currentChatProjectAccess(activeWorkspaceId,latestComparisonWorkspace,expected,latestAccess)
    fun currentProjectShelf(expected:ExtensionShelf?):Boolean=
        expected!=null&&latestComparisonWorkspace==activeWorkspaceId&&latestShelf===expected
    val gate = remember(activeWorkspaceId) { ToolGate(InterventionLedger(ProjectRecords(context,activeWorkspaceId),"Chat")) }
    val planKey = "chat-plan-$activeWorkspaceId"
    var planning by remember(planKey) { mutableStateOf(preferences.getBoolean(planKey,false)) }
    fun setPlanMode(value: Boolean) {
        planning = value
        preferences.edit().putBoolean(planKey,value).apply()
    }
    var showPermissions by remember { mutableStateOf(false) }
    var permissions by remember(activeWorkspaceId) {
        mutableStateOf(ChatPermissions.read(preferences, activeWorkspaceId))
    }
    var commandReport by remember(activeWorkspaceId,boundAccess?.workspaceId,boundAccess?.directory) {
        mutableStateOf<ScopedChatCommandReceipt?>(null)
    }
    var showTools by remember { mutableStateOf(false) }
    var lookup by remember { mutableStateOf<Boolean?>(null) }
    var seen by remember { mutableStateOf<Long?>(null) }
    var showProviders by remember { mutableStateOf(false) }
    var savingRoom by remember(activeWorkspaceId) { mutableStateOf(false) }
    var deletingThread by remember(activeWorkspaceId) { mutableStateOf(false) }
    val options = ChatTool.entries.filter {
        when (it) {
            ChatTool.INSTALL -> boundAccess?.developer == true
            ChatTool.WEB, ChatTool.SEARCH -> true
            else -> boundAccess != null
        }
    }
    val toolKey = "chat-tools-$activeWorkspaceId"
    var enabledTools by remember(activeWorkspaceId,options) {
        mutableStateOf(availableTools(preferences,activeWorkspaceId,options))
    }
    var showKeyDialog by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    // A picker request has exactly one entry page. In particular, reopening a
    // different entry before the previous dialog's disposal must not reuse its
    // mode or leave another entry flag selected.
    fun openModelsPicker(){if(savingRoom||deletingThread)return;showKeyDialog=false;showProviders=false;showModelSheet=true}
    fun openConnectionPicker(){if(savingRoom||deletingThread)return;showModelSheet=false;showProviders=false;showKeyDialog=true}
    fun openProvidersPicker(){if(savingRoom||deletingThread)return;showKeyDialog=false;showModelSheet=false;showProviders=true}
    // Network, terminal and durable chat operations use the Android Main
    // dispatcher, while retaining the composition scope's parent Job. Do not
    // run their cancellation/unwind continuations on a frame-deferring UI
    // recomposition/test dispatcher.
    val operationOwner = remember { ChatOperationOwner() }
    var stopTransportChild by remember(activeWorkspaceId){mutableStateOf<(() -> Unit)?>(null)}
    var providerStopRequested by remember(activeWorkspaceId){mutableStateOf(false)}
    var workers by remember(activeWorkspaceId) { mutableStateOf(emptyList<ChatAgent>()) }
    var offerSynthesis by remember(activeWorkspaceId) { mutableStateOf(false) }
    val roomTeams = remember(context,activeWorkspaceId) { ChatRoomTeamMemory(context,activeWorkspaceId) }
    var rememberRoomTeam by remember(activeWorkspaceId) { mutableStateOf(false) }
    var roomNeedsReview by remember(activeWorkspaceId) { mutableStateOf(false) }
    val compare = workers.isNotEmpty()
    // Local, route-bound capability evidence only. Opening this control must
    // never refresh the provider catalogue or initiate a metered request.
    var thinkingEvidence by remember(route,routeDisplayBase,routeDisplayRevision,showModelSheet) {
        mutableStateOf<AiModelCapabilities?>(null)
    }
    var thinkingEvidenceReady by remember(route,routeDisplayBase,routeDisplayRevision,showModelSheet) {
        mutableStateOf(false)
    }
    LaunchedEffect(route,routeDisplayBase,routeDisplayRevision,showModelSheet,routeDisplaySafe){
        val selected=route
        val revision=routeDisplayRevision
        if(selected.cli!=null||selected.model.isBlank()){thinkingEvidenceReady=true;return@LaunchedEffect}
        if(revision.changing||routeDisplaySafe!=true)return@LaunchedEffect
        val evidence=withContext(Dispatchers.IO){
            runCatching{assistant.cachedModelCatalog(selected.provider,routeDisplayBase)?.takeIf{it.isFresh()}
                ?.models?.singleOrNull{it.modelId==selected.model}}.getOrNull()
        }
        if(route==selected&&assistant.modelSafetyDisplayEpoch()==revision){
            thinkingEvidence=evidence
            thinkingEvidenceReady=true
        }
    }
    val thinkingAvailability=chatThinkingAvailability(route,thinkingEvidence,
        checked=thinkingEvidenceReady&&routeDisplaySafe==true,comparing=compare)
    val thinkingKey=remember(route,routeDisplayBase){chatThinkingPreferenceKey(route,routeDisplayBase)}
    var thinkingRequested by remember(preferences,thinkingKey){mutableStateOf(preferences.getBoolean(thinkingKey,false))}
    val thinkingModeSelected=thinkingRequested&&thinkingAvailability.canToggle
    LaunchedEffect(thinkingKey,thinkingAvailability){
        if(thinkingAvailability==ChatThinkingAvailability.NATIVE&&thinkingRequested){
            thinkingRequested=false
            preferences.edit().remove(thinkingKey).apply()
        }
    }
    var showTeam by remember { mutableStateOf(false) }
    var deleting by remember(activeWorkspaceId) { mutableStateOf<AiConversationMessage?>(null) }
    var showAttachmentTray by remember { mutableStateOf(false) }
    var showSkills by remember(activeWorkspaceId,boundShelf) { mutableStateOf(false) }
    var explicitlyPickedSkillIds by remember(activeWorkspaceId,boundShelf) { mutableStateOf<Set<String>>(emptySet()) }
    var showRenameDialog by remember(activeWorkspaceId) { mutableStateOf(false) }
    var renameValue by remember(activeWorkspaceId) { mutableStateOf("") }
    var renameTarget by remember(activeWorkspaceId) { mutableStateOf<AiConversationThread?>(null) }
    var deleteTarget by remember(activeWorkspaceId) { mutableStateOf<AiConversationThread?>(null) }

    var currentThread by remember(activeWorkspaceId) { mutableStateOf<AiConversationThread?>(null) }
    // Publish the follow preference together with thread selection, rather than resetting it
    // from a later recomposition which can race a recorded-reply jump.
    var followReplies by remember(activeWorkspaceId) { mutableStateOf(true) }
    var pendingFollowUp by remember(activeWorkspaceId,currentThread?.id) { mutableStateOf<AiConversationMessage?>(null) }
    LaunchedEffect(listState,activeWorkspaceId,currentThread?.id) {
        listState.interactionSource.interactions.collect { if(it is DragInteraction.Start)followReplies=false }
    }
    var voiceStatus by remember(activeWorkspaceId, currentThread?.id) { mutableStateOf(OfflineVoiceStatus()) }
    var voiceConversation by remember(activeWorkspaceId) { mutableStateOf(false) }
    var voiceConversationThread by remember(activeWorkspaceId) { mutableStateOf<String?>(null) }
    var queuedVoice by remember(activeWorkspaceId) { mutableStateOf<AiConversationMessage?>(null) }
    var voiceDictating by remember(activeWorkspaceId) { mutableStateOf(false) }
    var voiceForeground by remember(activeWorkspaceId) { mutableStateOf(context.voiceReplyLifecycle()?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false) }
    val offlineVoice = remember(context, activeWorkspaceId, currentThread?.id) { OfflineReplyVoice(context) { voiceStatus = it } }
    DisposableEffect(offlineVoice, context) {
        val lifecycle = context.voiceReplyLifecycle()
        val stopWhenHidden = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) voiceForeground = true
            if (event == Lifecycle.Event.ON_STOP) {
                voiceForeground = false
                queuedVoice = null
                offlineVoice.stop()
                if (!voiceDictating) voiceConversation = false
            }
        }
        lifecycle?.addObserver(stopWhenHidden)
        onDispose {
            lifecycle?.removeObserver(stopWhenHidden)
            offlineVoice.close()
        }
    }
    var showChatActions by remember(activeWorkspaceId, currentThread?.id) { mutableStateOf(false) }
    fun openChatActions(){historyFocus.clearFocus(force=true);historyKeyboard?.hide();showChatActions=true}
    var showPromptRecipes by remember(activeWorkspaceId,currentThread?.id){mutableStateOf(false)}
    var showProjectExcerpt by remember(activeWorkspaceId,currentThread?.id,boundAccess?.workspaceId,
        boundAccess?.directory,boundAccess?.excerptStorage){mutableStateOf(false)}
    val promptRecipeStore=remember(context.applicationContext,activeWorkspaceId){ChatPromptRecipeStore(ProjectRecords(context.applicationContext,activeWorkspaceId))}
    var showContextInspector by remember(activeWorkspaceId, currentThread?.id) { mutableStateOf(false) }
    var contextReceipt by remember(activeWorkspaceId) { mutableStateOf<ChatContextReceipt?>(null) }
    var retainContextReceipt by remember(activeWorkspaceId) { mutableStateOf(false) }
    var receiptRetentionBusy by remember(activeWorkspaceId) { mutableStateOf(false) }
    var receiptRetentionError by remember(activeWorkspaceId) { mutableStateOf(false) }
    var comparisonReceipt by remember(activeWorkspaceId) { mutableStateOf<ChatComparisonReceipt?>(null) }
    var showComparisonReview by remember(activeWorkspaceId, currentThread?.id) { mutableStateOf(false) }
    val decisionMemory = remember(context, activeWorkspaceId) { ProjectDecisionMemory(context, activeWorkspaceId) }
    val decisionKey = "chat-use-project-decisions-$activeWorkspaceId"
    var includeDecisions by remember(activeWorkspaceId) { mutableStateOf(preferences.getBoolean(decisionKey, false)) }
    var showArchitectureMemory by remember(activeWorkspaceId) { mutableStateOf(false) }
    var showOlderChatMemory by remember(activeWorkspaceId) { mutableStateOf(false) }
    // A project capability replacement closes the old dialog. Never silently
    // reopen a reviewed excerpt or checkpoint against another project.
    var showPairedCheckpoints by remember(activeWorkspaceId,boundAccess?.workspaceId,boundAccess?.directory,
        boundAccess?.pairedCheckpoints) { mutableStateOf(false) }
    val architectureMemory = remember(context,activeWorkspaceId) { ProjectArchitectureMemory(context,activeWorkspaceId) }
    var showProjectDecisions by remember(activeWorkspaceId) { mutableStateOf(false) }
    val correctionMemory = remember(context,activeWorkspaceId) { ProjectCorrectionMemory(context,activeWorkspaceId) }
    var includeCorrections by remember(activeWorkspaceId) { mutableStateOf(preferences.getBoolean(correctionShareKey(activeWorkspaceId),false)) }
    var showProjectCorrections by remember(activeWorkspaceId) { mutableStateOf(false) }
    val aiRuleMemory = remember(context,activeWorkspaceId) { ProjectAiRuleMemory(context,activeWorkspaceId) }
    var showAiRules by remember(activeWorkspaceId) { mutableStateOf(false) }
    var showWorkspaceTasks by remember(activeWorkspaceId) { mutableStateOf(false) }
    var newlySavedTask by remember(activeWorkspaceId) { mutableStateOf<com.astracode.connectors.AiWorkspaceTask?>(null) }
    var taskRevision by remember(activeWorkspaceId) { mutableStateOf(0) }
    val memory = remember(activeWorkspaceId, currentThread?.id) { currentThread?.let { ThreadMemory(it.id) } }
    var messages by remember(activeWorkspaceId) { mutableStateOf(emptyList<AiConversationMessage>()) }
    var history by remember(activeWorkspaceId) { mutableStateOf(emptyList<AiOrganizedThread>()) }
    var historySearch by remember(activeWorkspaceId) { mutableStateOf("") }
    var historyLoading by remember(activeWorkspaceId) { mutableStateOf(false) }
    val inboxes=remember(activeWorkspaceId){ChatInboxUiState()}
    val drafts = draftStore ?: remember(activeWorkspaceId) {
        ChatDrafts(preferences.getString("active_ai_thread_" + activeWorkspaceId, null), initialPrompt)
    }
    val disk = remember(activeWorkspaceId, preferences) { DraftRecovery(context, preferences, activeWorkspaceId) }
    val draft by drafts.text
    val files = drafts.attachments[drafts.current].orEmpty()
    val pendingQuestionRow=messages.lastOrNull{it.threadId==currentThread?.id&&it.role==AiConversationRole.ASSISTANT&&
        !(it.content==INTERRUPTED_USAGE_NOTICE&&it.activity.isEmpty())}?.takeIf{ChatQuestionProtocol.parse(it.content)!=null}
    val completedPlan=remember(messages,currentThread?.id){completedChatPlan(messages,currentThread?.id)}
    val draftScope = remember(draft,files.size,planning,compare,route.cli,pendingQuestionRow?.id,thinkingModeSelected) {
        val proposed=chatDraftScope(draft,files.size,planning,compare,route.cli!=null)
        when{
            pendingQuestionRow!=null&&proposed==ChatDraftScope.Literal->ChatDraftScope.Development
            proposed==ChatDraftScope.Literal&&thinkingModeSelected->ChatDraftScope.GuidedLiteral
            else->proposed
        }
    }
    var confirmingFiles by remember(drafts.current) { mutableStateOf(false) }
    var pickingFor by remember { mutableStateOf<String?>(null) }
    fun updateDraft(value: String) {
        drafts.edited()
        drafts.text.value = value
        disk.save(drafts.current, value)
    }
    LaunchedEffect(drafts.current, disk.enabled) {
        if (disk.enabled) {
            val target = drafts.current
            drafts.restore(target, disk.load(target))
        }
    }
    var threadGeneration by remember(activeWorkspaceId) { mutableStateOf(0) }
    var opening by remember(activeWorkspaceId) {
        mutableStateOf(!preferences.getString("active_ai_thread_" + activeWorkspaceId, null).isNullOrBlank())
    }
    var chatError by remember { mutableStateOf<String?>(null) }
    var isSending by remember { mutableStateOf(false) }
    fun startChatOperation(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
        if (!isSending && !opening && !savingRoom && !deletingThread) operationOwner.start(scope,block)
    }
    // The response occupies one conversation item from preparation through its
    // last real delta. Separate local operations never masquerade as AI replies.
    var replySlots by remember(activeWorkspaceId) { mutableStateOf(ChatReplySlots()) }
    var pendingUserText by remember(activeWorkspaceId) { mutableStateOf<String?>(null) }
    var finishingReplyId by remember(activeWorkspaceId) { mutableStateOf<Long?>(null) }
    var committingReply by remember(activeWorkspaceId) { mutableStateOf(false) }
    val typing = remember(activeWorkspaceId) { ReplyTyping() }
    AnimateReply(typing)
    var streamedText by remember { mutableStateOf("") }
    var activityStatus by remember { mutableStateOf("") }
    val liveActions = remember(activeWorkspaceId) { androidx.compose.runtime.mutableStateListOf<MessageActivity>() }
    var reasoningPreviews by remember(activeWorkspaceId) { mutableStateOf(emptyList<AiStreamEvent.PublicReasoning>()) }
    var activityEvents by remember { mutableStateOf(emptyList<String>()) }
    var agentProgress by remember(activeWorkspaceId) { mutableStateOf(emptyList<ComparisonAgentProgress>()) }
    var usage by remember { mutableStateOf<AiTokenUsage?>(null) }
    var voiceCapture by remember { mutableStateOf<ChatVoiceTarget?>(null) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val target = voiceCapture
        voiceCapture = null
        voiceDictating = false
        if (result.resultCode == android.app.Activity.RESULT_OK &&
            target?.matches(activeWorkspaceId,currentThread?.id,threadGeneration,!opening && !isSending) == true) {
            val spoken = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val combined = mergeVoiceDraft(draft,spoken)
                if (combined == null) chatError = "Dictation is too long; your existing draft was kept."
                else updateDraft(combined)
            }
        }
    }
    fun dictate() {
        if (opening || isSending || voiceCapture != null) return
        voiceCapture = ChatVoiceTarget(activeWorkspaceId,currentThread?.id,threadGeneration)
        voiceDictating = true
        offlineVoice.stop()
        runCatching {
            voice.launch(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE,true))
        }.onFailure {
            voiceCapture = null
            voiceDictating = false
            chatError = "Install a speech recognizer to dictate messages."
        }
    }
    val slashSuggestions = remember(draft,boundAccess?.develop!=null) {
        val token = draft.takeIf { it.startsWith("/") && !it.contains('\n') }
            ?.takeIf { value -> value.none { character -> character.isWhitespace() } }
        val query = token?.removePrefix("/") ?: ""
        if (token == null) emptyList() else CHAT_SLASH_COMMANDS
            .filter { it.name!="/mission"||boundAccess?.develop!=null }
            .filter { it.name.removePrefix("/").startsWith(query, ignoreCase = true) }
            .take(6)
    }


    suspend fun openThread(thread: AiConversationThread) {
        if (isSending || savingRoom || deletingThread) return
        if(thread.id!=currentThread?.id)explicitlyPickedSkillIds=emptySet()
        voiceConversation = false
        queuedVoice = null
        offlineVoice.stop()
        threadGeneration++
        val generation = threadGeneration
        opening = true
        val (loaded,savedRoom) = try {
            withContext(Dispatchers.IO) { conversationStore.loadMessages(thread.id) to (if (preferences.getBoolean(roomTeamEnabledKey(thread.id),false)) runCatching { roomTeams.read(thread.id) }.getOrNull() else null) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            if (generation == threadGeneration) chatError = "Couldn’t open the conversation."
            return
        } finally {
            if (generation == threadGeneration) opening = false
        }
        if (isSending || generation != threadGeneration) return
        drafts.select(thread.id)
        explicitlyPickedSkillIds=emptySet()
        route = ChatRoute.read(preferences, thread.id)
        val restoredRoom = savedRoom?.resolve(teamChoices(preferences,route))
        workers = restoredRoom.orEmpty()
        rememberRoomTeam = restoredRoom != null
        roomNeedsReview = preferences.getBoolean(roomTeamEnabledKey(thread.id),false) && restoredRoom == null
        offerSynthesis = restoredRoom != null && savedRoom?.synthesis == true
        usage = null
        activityEvents = emptyList()
        agentProgress = emptyList()
        activityStatus = ""
        if (inboxes.pendingReviewJump?.first == thread.id) followReplies = false
        else if (currentThread?.id != thread.id) followReplies = true
        currentThread = thread
        contextReceipt = null
        commandReport = null
        messages = loaded
        replySlots = ChatReplySlots()
        typing.reset(); streamedText = ""
        chatError = if (roomNeedsReview) "Saved room team configuration changed. Review the team before sending." else null
        preferences.edit().putString("active_ai_thread_" + activeWorkspaceId, thread.id).apply()
        drawerState.close()
    }

    fun refreshHistory(query: String = historySearch) {
        val filter=inboxes.historyFilter
        val generation=++inboxes.historyGeneration
        historyLoading = true
        // Keep the existing same-filter/search rows composed during refresh. Clearing
        // them disposes an open per-row options popup before the user's next tap.
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { conversationStore.listOrganizedThreads(activeWorkspaceId, query, filter) }
            }
            if (generation==inboxes.historyGeneration&&query == historySearch&&filter==inboxes.historyFilter) {
                result.onSuccess { history = it }
                    .onFailure { inboxes.historyNotice="Conversation history could not be loaded." }
                historyLoading = false
            }
        }
    }

    fun openHistoryDrawer(){
        if(savingRoom||deletingThread)return
        historyKeyboard?.hide()
        historyFocus.clearFocus()
        // Changed search results are cleared; matching rows remain stable until refreshed.
        if(historySearch.isNotEmpty()){
            historySearch=""
            history=emptyList()
        }
        historyLoading=true
        // The drawer-open/search/filter effect performs the one actual refresh.
        if(drawerState.isOpen)refreshHistory("")else scope.launch{drawerState.open()}
    }

    fun organizeThread(item:AiOrganizedThread,pin:Boolean?=null,archive:Boolean?=null){
        if(historyLoading||inboxes.historyMutating||isSending||opening)return
        inboxes.historyMutating=true
        inboxes.historyNotice=""
        scope.launch{
            try{
                check(withContext(Dispatchers.IO){conversationStore.setConversationOrganization(activeWorkspaceId,item.thread.id,pin,archive)})
                inboxes.historyNotice=when{
                    archive==true->"Archived. Conversation, open chat and drafts were kept."
                    archive==false->"Conversation restored to active history."
                    pin==true->"Conversation pinned in this project."
                    else->"Conversation unpinned."
                }
                refreshHistory()
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){inboxes.historyNotice="Conversation organization could not be updated."}
            finally{inboxes.historyMutating=false}
        }
    }

    fun branchConversation(message: AiConversationMessage) {
        val source = currentThread ?: return
        if (isSending || opening || savingRoom || deletingThread || message.threadId != source.id) return
        val branchRoute = route
        opening = true
        scope.launch {
            try {
                val fork = withContext(Dispatchers.IO) {
                    conversationStore.forkThread(activeWorkspaceId, source.id, message.id)
                }
                branchRoute.persist(preferences, fork.id)
                openThread(fork)
                refreshHistory()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                chatError = "Couldn’t branch this conversation."
            } finally {
                opening = false
            }
        }
    }

    fun createNewConversation() {
        if (isSending || savingRoom || deletingThread) return
        if(currentThread==null&&drafts.current==null&&!opening){
            // Already composing a new conversation. A second New action is
            // not consent to discard text or attachment selections.
            scope.launch{drawerState.close()}
            return
        }
        explicitlyPickedSkillIds=emptySet()
        voiceConversation = false
        queuedVoice = null
        offlineVoice.stop()
        threadGeneration++
        opening = false
        drafts.select(null)
        explicitlyPickedSkillIds=emptySet()
        currentThread = null
        // A new conversation uses the last explicitly selected app-wide route,
        // just like a restored unsent composer. Opening a historical thread
        // must not silently lend its private route or endpoint review to New.
        route = ChatRoute.read(preferences)
        followReplies = true
        inboxes.pendingReviewJump = null
        rememberRoomTeam = false
        roomNeedsReview = false
        offerSynthesis = false
        contextReceipt = null
        commandReport = null
        messages = emptyList()
        replySlots = ChatReplySlots()
        typing.reset(); streamedText = ""
        usage = null
        chatError = null
        activityStatus = ""
        workers = emptyList()
        activityEvents = emptyList()
        agentProgress = emptyList()
        preferences.edit().remove("active_ai_thread_" + activeWorkspaceId).apply()
        scope.launch { drawerState.close() }
    }


    suspend fun readDraftInbox():ChatDraftInboxState{
        val live=drafts.liveSlots().associateBy{it.threadId}
        var unavailable=false
        val saved=try{disk.retainedSlots().associateBy{it.threadId}}
            catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){unavailable=true;emptyMap<String?,AiRecoveredDraftSlot>()}
        val ids=(live.keys+saved.keys).distinct()
        val titles=withContext(Dispatchers.IO){
            ids.filterNotNull().mapNotNull{id->conversationStore.getThread(id)?.takeIf{it.workspaceId==activeWorkspaceId}?.let{id to it.title}}.toMap()
        }
        return ChatDraftInboxState(ids.mapNotNull{slot->
            val title=if(slot==null)"New unsent conversation"else titles[slot]?:return@mapNotNull null
            ChatDraftInboxEntry(slot,title,live[slot]?.chars?:0,live[slot]?.attachments?:0,saved[slot]?.savedAtEpochMillis,drafts.current==slot,
                saved[slot]?.version,live[slot]?.fingerprint)
        }.sortedWith(compareByDescending<ChatDraftInboxEntry>{it.active}.thenByDescending{it.retainedAt?:0L}.thenBy{it.title}),unavailable)
    }

    LaunchedEffect(activeWorkspaceId,inboxes.showDraftInbox,inboxes.draftInboxRevision,disk.enabled){
        if(!inboxes.showDraftInbox)return@LaunchedEffect
        inboxes.draftInboxLoading=true
        try{inboxes.draftInboxState=readDraftInbox()}
        catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(_:Exception){inboxes.draftInboxState=null;inboxes.draftInboxNotice="Could not read this project's draft list."}
        finally{inboxes.draftInboxLoading=false}
    }

    fun resumeInboxDraft(entry:ChatDraftInboxEntry){
        if(inboxes.draftInboxLoading||inboxes.draftInboxMutating||isSending||opening)return
        inboxes.draftInboxMutating=true;inboxes.draftInboxNotice=""
        scope.launch{
            try{
                val slot=entry.threadId
                val live=drafts.slotSnapshot(slot)
                val recovered=if(live.first.isBlank()&&entry.retainedAt!=null)disk.load(slot)else null
                if(live.first.isBlank()&&live.second.isEmpty()&&recovered.isNullOrBlank()){
                    inboxes.draftInboxNotice="This draft is no longer available or its encrypted copy could not be opened."
                    inboxes.draftInboxRevision++;return@launch
                }
                if(slot==null){
                    if(currentThread!=null)createNewConversation() else drawerState.close()
                }else{
                    val thread=withContext(Dispatchers.IO){conversationStore.getThread(slot)?.takeIf{it.workspaceId==activeWorkspaceId}}
                        ?:error("The original conversation is no longer available.")
                    if(currentThread?.id!=slot)openThread(thread)else drawerState.close()
                }
                check(drafts.current==slot&&currentThread?.id==slot){"The original draft slot could not be opened."}
                recovered?.let{drafts.resumeRetained(slot,it)}
                inboxes.showDraftInbox=false
                chatError="Draft reopened. Nothing was sent."
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){inboxes.draftInboxNotice="Could not reopen that draft. Existing drafts were kept."}
            finally{inboxes.draftInboxMutating=false}
        }
    }

    fun discardInboxDraft(entry:ChatDraftInboxEntry){
        if(inboxes.draftInboxLoading||inboxes.draftInboxMutating||isSending||opening)return
        if(drafts.slotFingerprint(entry.threadId)!=entry.liveFingerprint||
            (entry.retainedAt!=null&&entry.retainedVersion==null)){
            inboxes.draftInboxNotice="The draft changed after review. Its current text and selections were kept."
            inboxes.draftInboxRevision++;return
        }
        inboxes.draftInboxMutating=true;inboxes.draftInboxNotice=""
        val expected=drafts.slotSnapshot(entry.threadId)
        val retained=entry.retainedAt?.let{at->AiRecoveredDraftSlot(entry.threadId,at,requireNotNull(entry.retainedVersion))}
        scope.launch{
            try{
                val removed=disk.discard(entry.threadId,retained,expected.first.takeIf{entry.liveFingerprint!=null})
                if(!removed){
                    inboxes.draftInboxNotice="The draft changed or its saved copy could not be verified. Current contents were kept."
                    inboxes.draftInboxRevision++;return@launch
                }
                val current=drafts.slotSnapshot(entry.threadId)
                if(current==expected){
                    drafts.discardSlot(entry.threadId)
                    inboxes.draftInboxNotice="That unsent draft was discarded. Conversation and source files were kept."
                }else{
                    // A newly edited draft must win over an old asynchronous discard.
                    disk.save(entry.threadId,current.first)
                    inboxes.draftInboxNotice="The draft changed during removal. Its current text and selections were kept."
                }
                inboxes.draftInboxRevision++
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){inboxes.draftInboxNotice="Could not discard this draft. Its live contents were kept."}
            finally{inboxes.draftInboxMutating=false}
        }
    }

    LaunchedEffect(activeWorkspaceId,inboxes.showReviewInbox,inboxes.reviewInboxRevision){
        if(!inboxes.showReviewInbox)return@LaunchedEffect
        inboxes.reviewInboxLoading=true
        try{inboxes.reviewInboxState=withContext(Dispatchers.IO){conversationStore.listReviewInbox(activeWorkspaceId)}}
        catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(_:Exception){inboxes.reviewInboxState=null;inboxes.reviewInboxNotice="Could not read this project's recorded action receipts."}
        finally{inboxes.reviewInboxLoading=false}
    }

    fun openInboxReview(entry:AiReviewEntry){
        if(inboxes.reviewInboxLoading||inboxes.reviewInboxMutating||isSending||opening)return
        inboxes.reviewInboxMutating=true;inboxes.reviewInboxNotice=""
        scope.launch{
            try{
                val thread=withContext(Dispatchers.IO){conversationStore.getThread(entry.threadId)?.takeIf{it.workspaceId==activeWorkspaceId}}
                    ?:error("Conversation no longer available.")
                inboxes.pendingReviewJump=entry.threadId to entry.messageId
                if(currentThread?.id!=thread.id)openThread(thread)else{
                    followReplies=false
                    drawerState.close()
                }
                if(currentThread?.id==thread.id)inboxes.showReviewInbox=false
                else{inboxes.pendingReviewJump=null;inboxes.reviewInboxNotice="The original conversation could not be opened."}
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){inboxes.pendingReviewJump=null;inboxes.reviewInboxNotice="Could not open that recorded reply."}
            finally{inboxes.reviewInboxMutating=false}
        }
    }

    fun acknowledgeInboxReview(entry:AiReviewEntry,acknowledged:Boolean){
        val fingerprint=entry.fingerprint?:return
        if(inboxes.reviewInboxLoading||inboxes.reviewInboxMutating)return
        inboxes.reviewInboxMutating=true;inboxes.reviewInboxNotice=""
        scope.launch{
            try{
                val saved=withContext(Dispatchers.IO){conversationStore.setReviewAcknowledged(activeWorkspaceId,entry.messageId,fingerprint,acknowledged)}
                inboxes.reviewInboxNotice=if(!saved)"The recorded evidence changed. Inspect the new receipt before acknowledging."
                    else if(acknowledged)"Acknowledgment saved. No repair was performed." else "Marked for review again."
                inboxes.reviewInboxRevision++
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(_:Exception){inboxes.reviewInboxNotice="Could not save the review acknowledgment."}
            finally{inboxes.reviewInboxMutating=false}
        }
    }


    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val target = pickingFor
        if (uris.isNotEmpty()) scope.launch {
            try {
                val selected = withContext(Dispatchers.IO) { uris.map { ChatFile.inspect(context,it) } }
                if (drafts.current == target) {
                    drafts.attachments[target] = (drafts.attachments[target].orEmpty() + selected).distinctBy { it.uri }
                    chatError = null
                }
            } catch (_: Exception) { chatError = "Couldn’t open the selected documents." }
        }
    }
    fun pickFiles() {
        pickingFor = drafts.current
        showAttachmentTray = false
        documentPicker.launch(arrayOf("*/*"))
    }

    LaunchedEffect(activeWorkspaceId) {
        val rememberedId = preferences.getString("active_ai_thread_" + activeWorkspaceId, null)
        if (!rememberedId.isNullOrBlank()) {
            val generation = threadGeneration
            try {
                val existing = withContext(Dispatchers.IO) {
                    conversationStore.getThread(rememberedId)?.takeIf { it.workspaceId == activeWorkspaceId }
                }
                if (generation != threadGeneration) return@LaunchedEffect
                if (existing != null) openThread(existing) else {
                    preferences.edit().remove("active_ai_thread_" + activeWorkspaceId).apply()
                    drafts.select(null)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                chatError = "Couldn’t restore the conversation."
            } finally {
                if (generation == threadGeneration) opening = false
            }
        }
    }

    LaunchedEffect(historySearch,inboxes.historyFilter, activeWorkspaceId, drawerState.currentValue) {
        if (drawerState.isOpen) {
            delay(180)
            refreshHistory(historySearch)
        }
    }


    // Freeze the structure for each lazy interval provider; asynchronous restoration must not
    // change the list or conditional item count while a prior measure/scroll is in progress.
    val renderedMessages=messages.toList()
    val renderedWelcome=renderedMessages.isEmpty()&&!isSending&&chatError==null
    val renderedPendingUser=pendingUserText
    val renderedReplySlots=replySlots
    val renderedReplyKey=renderedReplySlots.activeKey.takeIf { isSending }
    val renderedReply=renderedReplyKey!=null
    val renderedFinishing=finishingReplyId.takeIf { isSending }
    val renderedLocalStatus=isSending&&!renderedReply&&renderedFinishing==null
    val renderedLiveActionCount=if(renderedReply)liveActions.size else 0
    val renderedHasMetrics=renderedReply&&usage!=null
    // A stable trailing anchor lands at the bottom of a long reply, not the top of its lazy item.
    // Manual reading/selection must not be interrupted by new chunks.
    val renderedCount=renderedMessages.size+(if(renderedWelcome)1 else 0)+(if(renderedPendingUser!=null)1 else 0)+
        (if(renderedReply)1 else 0)+(if(renderedLocalStatus)1 else 0)+1
    LaunchedEffect(renderedMessages.size, streamedText.length / 128, typing.shown / 128, typing.finalParsed,
        renderedPendingUser!=null, renderedReply, renderedLocalStatus, renderedFinishing,renderedLiveActionCount,renderedHasMetrics,
        followReplies,inboxes.pendingReviewJump) {
        if(followReplies&&inboxes.pendingReviewJump==null&&renderedCount>1&&!renderedWelcome)listState.requestScrollToItem(renderedCount-1)
    }
    LaunchedEffect(inboxes.pendingReviewJump,currentThread?.id,renderedMessages.size,opening){
        val target=inboxes.pendingReviewJump?:return@LaunchedEffect
        if(currentThread?.id==target.first&&!opening){
            val index=renderedMessages.indexOfFirst{it.id==target.second}
            followReplies=false
            if(index>=0)listState.requestScrollToItem(index)else chatError="The recorded reply is no longer retained."
            inboxes.pendingReviewJump=null
        }
    }

    // Handle local commands before preparing provider context. Separate suspend state machine.
    suspend fun consumeLocalChatCommand(attached:List<ChatFile>,commandName:String,arguments:String):Boolean {
        fun consumeLocalDraft() {
            // Local commands replace the typed command with a notice or panel.
            // Release composer focus first so the IME cannot squeeze the result
            // out of the remaining viewport, particularly on narrow displays.
            historyFocus.clearFocus(force=true)
            historyKeyboard?.hide()
            updateDraft("")
        }
        if (commandName.startsWith("/")) {
            // No-argument navigation commands must not silently consume a
            // pasted request or strand attached files in a different thread.
            localChatCommandDraftError(commandName,arguments,attached.isNotEmpty())?.let {
                chatError = it
                historyFocus.clearFocus(force=true)
                historyKeyboard?.hide()
                return true
            }
            when (commandName) {
                "/mission", "/auto" -> {
                    if(boundAccess?.develop==null){
                        chatError="Standalone missions were removed. Use this chat to request project work.";return true
                    }
                    if (planning) { chatError = "Leave Plan mode to open autonomous development."; return true }
                    val missionRoute=route
                    val missionThread=currentThread?.id
                    if(chatRouteEndpointReviewRequired(preferences,missionThread,missionRoute)){
                        chatError="Review this custom provider and exact model before starting development.";openModelsPicker();return true
                    }
                    if(missionRoute.cli==null&&missionRoute.provider.customEndpoint&&!runCatching{
                            assistant.hasApiKeyForEndpoint(missionRoute.provider,preferences.getString("base_url_"+missionRoute.provider.id,"").orEmpty())
                        }.getOrDefault(false)){
                        chatError="Review the API key binding for this custom endpoint before starting development.";openConnectionPicker();return true
                    }
                    val missionHost=currentProjectUiAccess()
                    if (missionHost?.develop == null || attached.isNotEmpty()) chatError = "Open a project and remove attachments to start development."
                    else {
                        val missionWorkspace=activeWorkspaceId;val missionGeneration=threadGeneration;val missionDraft=draft
                        isSending=true;activityStatus="Checking model selection…"
                        val safe=try{
                            missionRoute.model.isBlank()||withContext(Dispatchers.IO){
                                assistant.providerModelIdIsSafe(missionRoute.provider,missionRoute.model,
                                    if(missionRoute.cli==null)preferences.getString("base_url_"+missionRoute.provider.id,"").orEmpty()else "")
                            }
                        }finally{isSending=false;activityStatus=""}
                        if(!safe){routeDisplaySafe=false;chatError="Selected model ID is not safe to send. Review the exact model.";openModelsPicker();return true}
                        if(latestComparisonWorkspace!=missionWorkspace||threadGeneration!=missionGeneration||currentThread?.id!=missionThread||
                            route!=missionRoute||draft!=missionDraft||drafts.attachments[drafts.current].orEmpty().isNotEmpty()){
                            chatError="Conversation or model changed. Review before starting development.";return true
                        }
                        if(!persistReviewedChatMissionRoute(preferences,missionThread,missionRoute)){
                            chatError="Review this custom provider and exact model before starting development.";openModelsPicker()
                        }else {
                            val start=currentProjectUiAccess(missionHost)?.develop
                            if(start==null)chatError="Project changed. Review before starting development."
                            else{start(arguments);updateDraft("")}
                        }
                    }
                    return true
                }
                "/help" -> {
                    consumeLocalDraft()
                    val missionCommands=if(boundAccess?.develop!=null)", /mission, /auto" else ""
                    chatError = "Commands: /help"+missionCommands+", /new, /models, /provider, /history, /settings, /explain, /review, /fix, /tests"
                    return true
                }
                "/new" -> {
                    consumeLocalDraft()
                    createNewConversation()
                    chatError = "Started a new conversation."
                    return true
                }
                "/models", "/model" -> {
                    consumeLocalDraft()
                    openModelsPicker()
                    return true
                }
                "/provider" -> {
                    consumeLocalDraft()
                    openConnectionPicker()
                    return true
                }
                "/history" -> {
                    consumeLocalDraft()
                    openHistoryDrawer()
                    return true
                }
                "/settings" -> {
                    consumeLocalDraft()
                    showPermissions = true
                    return true
                }
            }
        }
        return false
    }

    suspend fun sendCurrentMessage() {
        val attached = drafts.attachments[drafts.current].orEmpty()
        // Wire normalization and the editable draft are separate. Restoring
        // a rejected/interrupted turn must not trim the user's text or turn
        // an attachment-only draft into the generated default prompt.
        val originalDraft = draft
        val raw = originalDraft.trim().ifBlank { if (attached.isEmpty()) "" else "Describe the attached files." }
        if (raw.isBlank() || isSending || opening || savingRoom || deletingThread) return
        val (commandName, commandArguments) = chatSlashParts(raw)
        if(consumeLocalChatCommand(attached,commandName,commandArguments))return
        val requestPrompt = if (raw.startsWith("/")) {
            val expanded = expandChatSlashCommand(raw)
            if (expanded == null) {
                chatError = if (commandName in CHAT_AI_COMMAND_INSTRUCTIONS) {
                    "Usage: " + commandName + " followed by the code or request."
                } else {
                    "Unknown command: " + commandName + ". Type /help to see available commands."
                }
                return
            }
            expanded
        } else raw
        if (requestPrompt.length > 30_000) {
            chatError = "Keep the typed message under 30,000 characters. Attach large files with Files."
            return
        }
        val selected = route
        val provider = selected.provider
        val model = selected.model
        val local = selected.cli
        val readOnly = planning
        val thinkingForTurn=thinkingModeSelected
        if (savingRoom) { chatError = "Wait for the room team settings to save."; return }
        if (roomNeedsReview) { chatError = "Review the saved room team or choose one model before sending."; showTeam = true; return }
        val team = if (compare) workers else emptyList()
        val synthesize = offerSynthesis && team.isNotEmpty() && !readOnly
        if((team.isEmpty()||synthesize)&&chatRouteEndpointReviewRequired(preferences,currentThread?.id,selected)){
            chatError="Review this custom provider and exact model before sending chat context."
            openModelsPicker();return
        }
        fun customEndpointStillMatches(destination:ChatRoute,approved:String):Boolean{
            if(destination.cli!=null||!destination.provider.customEndpoint)return true
            return runCatching{
                val before=com.astracode.connectors.providerEndpointIdentity(destination.provider,approved)
                val current=com.astracode.connectors.providerEndpointIdentity(destination.provider,preferences.getString("base_url_"+destination.provider.id,"").orEmpty())
                before==current
            }.getOrDefault(false)
        }
        fun customCredentialStillMatches(destination:ChatRoute,approved:String):Boolean =
            destination.cli!=null||!destination.provider.customEndpoint||
                runCatching{assistant.hasApiKeyForEndpoint(destination.provider,approved)}.getOrDefault(false)
        if (team.isNotEmpty() && (!teamChoices(preferences,selected).containsAll(team)||team.any{!customEndpointStillMatches(it.route,it.baseUrl)})) {
            chatError = "Team configuration changed. Review the model team before sending."
            showTeam = true
            return
        }
        if (readOnly && (if (team.isEmpty()) local != null else team.any { it.route.cli != null })) {
            chatError = "Choose an API model for Plan mode. External CLI tools manage their own permissions."
            return
        }
        val baseUrl = preferences.getString("base_url_" + provider.id, "").orEmpty()
        if((team.isEmpty()||synthesize)&&!customEndpointStillMatches(selected,baseUrl)){
            chatError="Custom provider destination changed. Review the model before sending.";openModelsPicker();return
        }
        if((team.isEmpty()||synthesize)&&!customCredentialStillMatches(selected,baseUrl)){
            chatError="Review the API key binding for this custom provider endpoint before sending chat context."
            openConnectionPicker();return
        }
        val unreviewedTeamCredential=team.firstOrNull{!customCredentialStillMatches(it.route,it.baseUrl)}
        if(unreviewedTeamCredential!=null){
            chatError="Review the API key binding for "+unreviewedTeamCredential.route.label+" in the team before sending."
            showTeam=true;return
        }
        if(team.isEmpty()&&local==null&&model.isBlank()){openModelsPicker();return}
        // Check exact locally stored credentials before a model ID can enter a
        // saved user message, activity label, usage record, attachment upload or request.
        val modelTargets=buildList<Triple<ChatRoute,String,Boolean>>{
            // The selected primary route is also persisted for team-only turns.
            if(team.isEmpty()||synthesize||selected.model.isNotBlank())add(Triple(selected,baseUrl,true))
            team.forEach{add(Triple(it.route,it.baseUrl,false))}
        }.filter{(destination,_,_)->destination.cli==null||destination.model.isNotBlank()}
        suspend fun unsafeModelTarget()=withContext(Dispatchers.IO){
            modelTargets.firstOrNull{(destination,endpoint,_)->
                !assistant.providerModelIdIsSafe(destination.provider,destination.model,if(destination.cli==null)endpoint else "")
            }
        }
        fun showUnsafeModel(target:Triple<ChatRoute,String,Boolean>){
            chatError="A selected model ID contains credential or endpoint data or is invalid. Review the model settings. Nothing was sent."
            if(target.third){routeDisplaySafe=false;openModelsPicker()}else showTeam=true
        }
        val modelCheckWorkspace=activeWorkspaceId
        val modelCheckThread=currentThread?.id
        val modelCheckGeneration=threadGeneration
        val modelCheckDraft=originalDraft
        isSending=true
        activityStatus="Checking model selection…"
        val unsafeTarget=try{unsafeModelTarget()}finally{isSending=false;activityStatus=""}
        if(latestComparisonWorkspace!=modelCheckWorkspace||currentThread?.id!=modelCheckThread||
            threadGeneration!=modelCheckGeneration||draft!=modelCheckDraft||route!=selected||
            drafts.attachments[drafts.current].orEmpty()!=attached||(team.isNotEmpty()&&workers!=team)){
            chatError="The conversation or selected model changed. Review your draft before sending."
            return
        }
        if(unsafeTarget!=null){showUnsafeModel(unsafeTarget);return}
        if (team.isEmpty() && local == null) {
            if (!runCatching { replySource?.configured(provider) ?: assistant.isConfigured(provider) }.getOrDefault(false)) {
                openConnectionPicker()
                return
            }
            if (model.isBlank()) {
                openModelsPicker()
                return
            }
        }
        if (team.any { agent -> agent.route.cli == null &&
                !runCatching { assistant.isConfigured(agent.route.provider) }.getOrDefault(false) }) {
            chatError = "Connect every selected provider or update your team."
            return
        }
        if (((local != null && team.isEmpty()) || team.any { it.route.cli != null }) && !PhoneRuntime.granted(context)) {
            chatError = "Connect Termux under Tools → Toolchains first."
            return
        }
        fileProblem(attached,selected,team.isNotEmpty())?.let { chatError = it; return }
        // A short reply to a concrete model question must not lose that
        // question on the standalone greeting path.
        val previousQuestion=messages.lastOrNull{it.threadId==currentThread?.id&&it.role==AiConversationRole.ASSISTANT&&
            !(it.content==INTERRUPTED_USAGE_NOTICE&&it.activity.isEmpty())}?.takeIf{ChatQuestionProtocol.parse(it.content)!=null}
        val priorPlan=if(readOnly)completedChatPlan(messages,currentThread?.id)else null
        val recallAvailable=currentProjectUiAccess()!=null&&ChatTool.RECALL in enabledTools
        val standalonePrompt = team.isEmpty() && local == null && !readOnly && attached.isEmpty() && previousQuestion==null &&
            com.astracode.connectors.isStandaloneLiteralPrompt(raw)
        val literalOnly=standalonePrompt&&!thinkingForTurn
        val names = attached.joinToString("") { "\n📎 " + attachmentLabel(it.name) }
        val safePrompt = if(standalonePrompt)raw else AiSecretRedactor.redact(requestPrompt + names).content
        val prepared = mutableListOf<com.astracode.connectors.ChatMedia>()
        val pickedForTurn=explicitlyPickedSkillIds.toSet()
        val turnSkillShelf=boundShelf?:boundAccess?.shelf
        val selectedTurnSkills=turnSkillShelf?.skills.orEmpty().toList()
        val selectedSkillSet=selectedTurnSkills.toSet()
        fun skillSelectionCurrent():Boolean{
            val current=latestShelf?:latestAccess?.shelf
            return current===turnSkillShelf&&current?.skills.orEmpty().toSet()==selectedSkillSet
        }
        val actualId = if (team.isEmpty()) selected.id else "team"
        val actualModel = if (team.isEmpty()) selected.modelLabel else team.joinToString { it.role }.take(200)
        val workspaceId = activeWorkspaceId
        val agentLedger = latestAccess?.agentLedger
        queuedVoice = null
        offlineVoice.stop()
        isSending = true
        replySlots = replySlots.begin("chat-reply-"+java.util.UUID.randomUUID().toString())
        finishingReplyId = null
        committingReply=false
        providerStopRequested=false
        stopTransportChild=null
        // Show the pending user turn before the reply appears. Do not duplicate a
        // retry which already has the identical user message in the conversation.
        val retainedUser=messages.lastOrNull {
            !(it.role==AiConversationRole.ASSISTANT&&it.content==INTERRUPTED_USAGE_NOTICE&&it.activity.isEmpty())
        }?.takeIf{it.threadId==currentThread?.id&&it.role==AiConversationRole.USER&&it.content==safePrompt}
        pendingUserText=safePrompt.takeIf{retainedUser==null}
        chatError = null
        typing.reset(); streamedText = ""
        activityStatus = "Preparing request…"
        activityEvents = emptyList()
        agentProgress = emptyList()
        usage = null
        updateDraft("")
        liveActions.clear()
        reasoningPreviews=emptyList()
        val completed = liveActions
        var recordingThread: String? = null
        var responseCommitted=false
        var estimatedIn=0L
        val comparedUsage=mutableListOf<AiAgentUsage>()
        val startedAt = System.currentTimeMillis()

        // Only preparation owns attachment reads and local memory assembly. An early
        // abort returns null to the original try/finally, retaining exact cleanup order.
        suspend fun prepareChatTurn():PreparedChatTurn? {
            assistant.beginOperation()
            val limited = if (team.isEmpty()) local != null else team.any { it.route.cli != null }
            val cap = excerptLimit(attached, limited)
            val budget = TextUploadBudget()
            val excerpts = StringBuilder()
            val preparedReferences = mutableListOf<String>()
            for (file in attached) {
                activityStatus = "Preparing " + file.name
                withContext(Dispatchers.IO) {
                    fun stream() = requireNotNull(context.contentResolver.openInputStream(file.uri)) { "Reattach this file." }
                    if (file.kind == "text") {
                        val excerpt = stream().use { if (limited) readExcerpt(it,cap) else budget.read(it) }
                        excerpts.append(textAttachmentReference(file.name,excerpt))
                        preparedReferences += "Text reference · " + attachmentLabel(file.name).take(100) + " · " + excerpt.length + " prepared characters"
                    } else {
                        prepared += assistant.prepareMedia(provider,file.kind,file.mime,file.size,::stream)
                        preparedReferences += "Media prepared · " + attachmentLabel(file.name).take(100) + " · " + file.kind
                    }
                }
            }
            val preparedSkills=if(standalonePrompt)EfficientSkillContext(safePrompt,"",emptyList(),emptySet(),0,0,0)
            else withContext(Dispatchers.Default){
                prepareEfficientSkillContext(safePrompt+excerpts,safePrompt,selectedTurnSkills,pickedForTurn,
                    canLookup=ChatTool.SKILL in toolsForTurn(enabledTools,readOnly,comparison=team.isNotEmpty()),onDemand=true)
            }
            val question=if(readOnly)chatPlanRequest(preparedSkills.text,priorPlan?.id,recallAvailable) else preparedSkills.text
            val requiredQuestion=if(readOnly)chatPlanRequest(safePrompt+preparedSkills.mandatoryReference,priorPlan?.id,recallAvailable) else safePrompt+preparedSkills.mandatoryReference
            // The explicit custom endpoint must remain the reviewed exact destination through
            // asynchronous attachment preparation, before retaining any new conversation data.
            if((team.isEmpty()||synthesize)&&(!customEndpointStillMatches(selected,baseUrl)||
                    chatRouteEndpointReviewRequired(preferences,currentThread?.id,selected)||!customCredentialStillMatches(selected,baseUrl))||team.any{!customEndpointStillMatches(it.route,it.baseUrl)||!customCredentialStillMatches(it.route,it.baseUrl)}){
                updateDraft(originalDraft)
                chatError="A custom provider destination or API key binding changed during preparation. Review it before sending."
                if(team.isEmpty()||synthesize)openModelsPicker() else showTeam=true
                return null
            }
            if(!skillSelectionCurrent()){
                updateDraft(originalDraft);chatError="Selected skills changed during preparation. Review the draft before sending.";return null
            }
            val unsafePreparedModel=unsafeModelTarget()
            if(unsafePreparedModel!=null){updateDraft(originalDraft);showUnsafeModel(unsafePreparedModel);return null}
            excerpts.clear()
            excerpts.trimToSize()
            val thread = currentThread ?: withContext(Dispatchers.IO) {
                conversationStore.createThread(workspaceId, safePrompt.take(80))
            }
            if (drafts.current != thread.id && attached.isNotEmpty()) {
                drafts.attachments.remove(drafts.current)
                drafts.attachments[thread.id] = attached
            }
            drafts.select(thread.id)
            if (voiceConversation && voiceConversationThread == null && currentThread == null) voiceConversationThread = thread.id
            currentThread = thread
            if (rememberRoomTeam && team.isNotEmpty() && !preferences.getBoolean(roomTeamEnabledKey(thread.id),false)) {
                val selection=roomTeams.beginSelection(preferences,thread.id)
                try{
                    withContext(Dispatchers.IO) {
                        check(conversationStore.getThread(thread.id)?.workspaceId==workspaceId){"Conversation no longer exists."}
                        check(roomTeams.finishSelection(preferences,selection,team,offerSynthesis)) {
                            "Room team selection changed. Review the team before sending."
                        }
                    }
                }finally{roomTeams.abandonSelection(preferences,selection)}
            }
            selected.persist(preferences, thread.id)
            preferences.edit().putString("active_ai_thread_" + workspaceId, thread.id).apply()
            // Accounting-only interruption notices remain visible but are not answers or new context.
            val transcript = messages.filterNot {
                it.role==AiConversationRole.ASSISTANT && it.content==INTERRUPTED_USAGE_NOTICE && it.activity.isEmpty()
            }
            val retry = transcript.lastOrNull()?.takeIf {
                it.threadId == thread.id && it.role == AiConversationRole.USER && it.content == safePrompt
            }
            val cache = memory ?: ThreadMemory(thread.id)
            val contextLayers:ChatContextLayers
            val continuation:String
            val contextReferences:List<String>
            if(standalonePrompt){
                contextLayers=ChatContextLayers("","","","")
                continuation=""
                contextReferences=emptyList()
            }else{
                val projectDecisions = if (includeDecisions) withContext(Dispatchers.IO) {
                    runCatching { decisionMemory.list() }.getOrDefault(emptyList())
                } else emptyList()
                // Shared project AI rules are mandatory user-approved instructions, including
                // on tool continuations; never silently drop them on storage failure.
                val rulesContext=withContext(Dispatchers.IO){aiRuleMemory.read().context()}
                val projectCorrections=if(includeCorrections)withContext(Dispatchers.IO){
                    runCatching{correctionMemory.list()}.getOrDefault(emptyList())
                } else emptyList()
                val (architectureContext,twinSnapshot)=withContext(Dispatchers.IO){
                    val architecture=if(ui.shareArchitectureMemory)
                        projectArchitectureContext(runCatching{architectureMemory.read()}.getOrNull(),safePrompt)else ""
                    val twin=if(ChatTool.READ in enabledTools)runCatching{
                        val records=ProjectRecords(context,workspaceId)
                        if(records.read("workbench")["digitalTwinShare"]=="on")records.read(digitalTwinSlot)["snapshot"]?.let{DigitalTwinSnapshot.decode(it)}
                        else null
                    }.getOrNull()else null
                    architecture to twin
                }
                // Keep just enough direct dialogue for a coherent conversation.
                // No auto-injected older summaries, inherited skills/catalogs or
                // repeated optional project notes on each stateless tool step.
                val (first,followUp,necessaryReferences)=withContext(Dispatchers.Default){
                    cache.sync(transcript,retry?.id)
                    val project=projectMemoryRecords(safePrompt,projectDecisions,projectCorrections,architectureContext,emptyList())
                    val twin=taskProjectMetadata(safePrompt,null,twinSnapshot,null)
                    val referencedPlan=if(recallAvailable)priorPlan?.id?:Regex("""(?i)RECALL #([0-9]{1,19})@0""")
                        .find(safePrompt)?.groupValues?.get(1)?.toLongOrNull()else null
                    val omitIds=setOfNotNull(previousQuestion?.id,referencedPlan)
                    val initial=selectTaskContext(cache.leanChatRecords(safePrompt,omitIds,priorPlan?.id.takeUnless{recallAvailable})+project.records+twin.records,
                        rulesContext,safePrompt,LEAN_CHAT_MEMORY_BYTES,project.excluded)
                    // Share-enabled explicit project rules are necessary even on a
                    // stateless continuation. All optional initial dialogue/notes
                    // are omitted; the model can use RECALL or tools if needed.
                    val repeated=selectTaskContext(emptyList(),rulesContext,safePrompt,0)
                    val exactQuestion=previousQuestion?.takeIf{it.threadId==thread.id}?.let{
                        "Previous question being answered:\n"+AiSecretRedactor.redact(ChatProtocol.referenceText(it.content)).content+"\n"
                    }.orEmpty()
                    val referencedDialogue=cache.necessaryContinuationReference(raw,recallAvailable,priorPlan?.id,omitIds)
                    Triple(initial,repeated,exactQuestion to referencedDialogue)
                }
                val (questionReference,continuationReference)=necessaryReferences
                contextLayers=first.layers.copy(recent=questionReference+first.layers.recent)
                continuation=questionReference+continuationReference+followUp.layers.wireText()
                contextReferences=(listOf(first.receipt("Initial context"),followUp.receipt("Continuation context if used"),
                    "No automatic older dialogue summaries or repeated optional context. Prior model question: "+contextUtf8(questionReference)+" UTF-8 bytes; explicit prior reference without recall: "+contextUtf8(continuationReference)+" UTF-8 bytes.")+
                    preparedReferences+preparedSkills.references).take(64)
            }
            if((team.isEmpty()||synthesize)&&(!customEndpointStillMatches(selected,baseUrl)||
                    chatRouteEndpointReviewRequired(preferences,thread.id,selected)||!customCredentialStillMatches(selected,baseUrl))||team.any{!customEndpointStillMatches(it.route,it.baseUrl)||!customCredentialStillMatches(it.route,it.baseUrl)}){
                updateDraft(originalDraft);chatError="A custom provider destination or API key binding changed. Review it before sending."
                if(team.isEmpty()||synthesize)openModelsPicker() else showTeam=true
                return null
            }
            val providerCacheEnabled=!standalonePrompt && withContext(Dispatchers.IO){runCatching{ProjectRecords(context,workspaceId).read("workbench")["providerCacheShare"]=="on"}.getOrDefault(false)}
            val historyContext = contextLayers.wireText()
            val unsafeStoredModel=unsafeModelTarget()
            if(unsafeStoredModel!=null){updateDraft(originalDraft);showUnsafeModel(unsafeStoredModel);return null}
            if(retry==null)commitChatMessage(persist={
                conversationStore.appendMessage(
                    threadId = thread.id,
                    role = AiConversationRole.USER,
                    content = safePrompt,
                    providerId = actualId,
                    modelId = actualModel,
                    estimatedInputTokens = safePrompt.toByteArray(Charsets.UTF_8).size.toLong() / 4L,
                )
            },publish={userMessage->
                messages=messages+userMessage
                pendingUserText=null
            }) else pendingUserText=null

            recordingThread = thread.id
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            return PreparedChatTurn(thread,cache,contextLayers,continuation,contextReferences,providerCacheEnabled,question,requiredQuestion,historyContext)
        }

        // Provider/streaming, outcome accounting and verified message commit are
        // separate from the preparation state machine; all outer recovery state is shared.
        suspend fun dispatchPreparedChatTurn(turn:PreparedChatTurn) {
            val thread=turn.thread
            val cache=turn.cache
            val contextLayers=turn.contextLayers
            val continuation=turn.continuation
            val contextReferences=turn.contextReferences
            val providerCacheEnabled=turn.providerCacheEnabled
            val question=turn.question
            val requiredQuestion=turn.requiredQuestion
            val historyContext=turn.historyContext
            fun recordLive(event: MessageActivity) {
                if (completed.size >= 100) {
                    val summary = completed.indexOfFirst { it.kind == ActivityKind.SUMMARY }
                    if (summary >= 0) completed.removeAt(summary)
                    else if (event.kind == ActivityKind.SUMMARY) return
                    else completed.removeAt(0)
                }
                completed.add(event)
            }
            val linux = preferences.getBoolean("cli_debian", false)
            val turnId = java.util.UUID.randomUUID().toString()
            var includedFollowUp = false
            suspend fun reply(destination: ChatRoute, endpoint: String, task: String, stream: Boolean,
                comparisonRole: String? = null,requiredTask:String=requiredQuestion): String {
                val label = destination.label + " · " + destination.modelLabel
                val soloPublicRefusal=mayDisplayPublicRefusal(team.isEmpty(),comparisonRole,readOnly,destination.cli==null)
                val startingHost=currentProjectUiAccess()
                check(boundAccess==null||startingHost!=null){"Project changed. Open the active project and send again."}
                check(skillSelectionCurrent()){"Selected skills changed. Review the active project and send again."}
                val scopedTools=enabledTools.filterTo(linkedSetOf()){startingHost!=null||it in setOf(ChatTool.WEB,ChatTool.SEARCH)}
                val tools = toolsForTurn(scopedTools,readOnly,comparison = comparisonRole != null)
                val startingPermissions=permissions
                val startingDirectory=startingHost?.directory
                val startingAccessId=startingHost?.workspaceId
                val startingOffline=com.astracode.connectors.AstraOfflineNetwork.enabled
                fun resultScopeCurrent(tool:ChatTool):Boolean=
                    latestComparisonWorkspace==workspaceId&&currentThread?.id==thread.id&&skillSelectionCurrent()&&
                    latestAccess?.workspaceId==startingAccessId&&latestAccess?.directory==startingDirectory&&
                    (startingDirectory!=null||tool in setOf(ChatTool.SEARCH,ChatTool.WEB))&&
                    permissions==startingPermissions&&ChatPermissions.read(preferences,workspaceId)==startingPermissions&&
                    planning==readOnly&&preferences.getBoolean(planKey,false)==readOnly&&
                    com.astracode.connectors.AstraOfflineNetwork.enabled==startingOffline&&tool in tools&&
                    toolsForTurn(enabledTools,readOnly,comparison=comparisonRole!=null)==tools&&
                    toolsForTurn(availableTools(preferences,workspaceId,options),readOnly,comparison=comparisonRole!=null)==tools&&
                    (!com.astracode.connectors.AstraOfflineNetwork.enabled||tool !in setOf(ChatTool.SEARCH,ChatTool.WEB,ChatTool.INSTALL,ChatTool.DELEGATE,ChatTool.IMPORT_SKILLS))&&
                    customEndpointStillMatches(destination,endpoint)&&customCredentialStillMatches(destination,endpoint)&&
                    (comparisonRole!=null||!chatRouteEndpointReviewRequired(preferences,thread.id,destination))
                val host = startingHost?.let { original ->
                    fun current(): ChatAccess {
                        val active = requireNotNull(latestAccess)
                        check(active.workspaceId == original.workspaceId && active.directory == original.directory &&
                            latestComparisonWorkspace == workspaceId) { "Project changed. Start a new request." }
                        return active
                    }
                    original.copy(recall = cache::recall, mcpRuntime = { current().shelf?.takeIf{it.workspaceId==workspaceId}?.mcp }, checkpoint = { paths, _ ->
                        current().checkpoint?.invoke(paths, turnId)
                    },execute = { call ->
                        val active = current()
                        if (call.tool == ChatTool.EDITOR || call.tool == ChatTool.REPLACE)
                            check(original.editor == active.editor) { "Active file changed. Read it again." }
                        active.execute(call)
                    }, command = original.command?.let {
                        { script, record -> requireNotNull(current().command).invoke(script, record) }
                    })
                }
                var firstCall = true
                val ask:suspend(String)->String = { taskPrompt ->
                    val prompt=withChatThinkingGuidance(taskPrompt,thinkingForTurn&&firstCall)
                    check(customEndpointStillMatches(destination,endpoint)&&customCredentialStillMatches(destination,endpoint)&&(comparisonRole!=null||
                        !chatRouteEndpointReviewRequired(preferences,thread.id,destination))){"Custom provider destination or credential binding changed; review before retrying."}
                    val followUp=!firstCall
                    fun requireCurrentResultScope(){
                        check(skillSelectionCurrent()){"Selected skills changed. Review the active project before sending or resuming results."}
                        if(followUp){
                            val scopedTool=tools.firstOrNull{it==ChatTool.RECALL}?:tools.firstOrNull{
                                !startingOffline||it !in setOf(ChatTool.SEARCH,ChatTool.WEB,ChatTool.INSTALL,ChatTool.DELEGATE,ChatTool.IMPORT_SKILLS)
                            }
                            if(scopedTool!=null) check(resultScopeCurrent(scopedTool)){
                                "Workspace or tool scope changed. Review permissions before resuming tool results."
                            }
                        }
                    }
                    requireCurrentResultScope()
                    if(destination.cli==null||destination.model.isNotBlank())check(withContext(Dispatchers.IO){
                        assistant.providerModelIdIsSafe(destination.provider,destination.model,if(destination.cli==null)endpoint else "")
                    }){"Selected model ID is not safe to send. Review the route."}
                    if (followUp) includedFollowUp = true
                    val history = if (firstCall) historyContext else continuation
                    firstCall = false
                    val inputEstimate = withContext(Dispatchers.Default) {
                        (history.toByteArray().size + prompt.toByteArray().size + 3L) / 4L
                    }
                    estimatedIn += inputEstimate
                    requireCurrentResultScope()
                    val cli = destination.cli
                    if (cli != null) {
                        activityStatus = "Waiting for " + cli.title
                        var returned=false
                        try {
                            PhoneRuntime.ask(context, cli, linux, destination.model, cliPrompt(history,prompt)).also { returned=true }
                        } finally {
                            val label=comparisonRole ?: "Chat request"
                            comparedUsage.add(AiAgentUsage(if(returned)label else "$label · interrupted",
                                destination.id,destination.modelLabel,null,inputEstimate))
                        }
                    } else if (!stream) {
                        askComparisonAgent(assistant,destination,endpoint,history,prompt,
                            requireNotNull(comparisonRole),inputEstimate) { comparedUsage.add(it) }
                    } else kotlinx.coroutines.coroutineScope {
                        typing.reset(); streamedText = ""
                        typing.allowPublicApproach=thinkingForTurn&&!readOnly&&team.isEmpty()
                        reasoningPreviews=emptyList()
                        val arrivals=ChatArrivalReceipts(usage)
                        val channel = Channel<ChatStreamArrival>(64)
                        val collector = launch {
                            // Real SSE deltas originate on IO. Batch only visual snapshots; never
                            // simulate tokens, block the collector on a frame, or discard usage/tools.
                            collectChatReply(channel, onText = { received ->
                                val visible=if(readOnly)visibleChatPlanStream(received)else received
                                streamedText = visible
                                typing.raw = visible
                            }, onEvent = { arrival ->
                                arrivals.claim(arrival)?.let(::recordLive)
                                when (val event=arrival.event) {
                                    is AiStreamEvent.TextDelta -> {
                                        if(event.text.isNotEmpty())activityStatus="Replying…"
                                    }
                                    is AiStreamEvent.Status -> activityStatus = if(event.message.startsWith("Connecting to ",ignoreCase=true))"Preparing response…" else event.message
                                    is AiStreamEvent.PublicReasoning -> {
                                        // A full public snapshot replaces that part, not answer text.
                                        // The independent arrival ledger records only completed parts.
                                        reasoningPreviews=reasoningPreviews.filter{it.part!=event.part}+
                                            listOfNotNull(event.takeUnless{it.completed||it.text.isBlank()})
                                    }
                                    is AiStreamEvent.ToolStarted -> {
                                        activityStatus = "Using " + AiSecretRedactor.redact(event.name).content.take(60)
                                        activityEvents = (activityEvents + activityStatus).takeLast(8)
                                    }
                                    is AiStreamEvent.ToolFinished -> activityStatus = if(event.succeeded)"Reading result" else "Tool returned an error"
                                    is AiStreamEvent.Usage -> usage = arrivals.totalUsage()
                                }
                            })
                        }
                        collector.invokeOnCompletion { channel.cancel() }
                        var returned=false
                        var publicRefusal:AiPublicRefusalReply?=null
                        val response=try {
                            awaitChatTransportChild(register={worker->
                                // Stop also closes the bounded channel so a callback blocked
                                // by visual backpressure is released immediately.
                                stopTransportChild={worker.cancel();channel.cancel()}
                            },stopped={providerStopRequested}){
                                requireCurrentResultScope()
                                val callback: (AiStreamEvent) -> Unit = { event ->
                                    // Evidence is observed before the cancellable UI handoff.
                                    // Completed tools may have returned just as Stop was pressed.
                                    val arrival=arrivals.observe(event)
                                    ensureActive()
                                    if(assistant.isCancellationRequested())throw AiRequestCancelledException()
                                    channel.trySendBlocking(arrival).getOrThrow()
                                }
                                val cacheScope=if(providerCacheEnabled)workspaceId else null
                                replySource?.send(destination.provider,destination.model,endpoint,history,prompt,prepared,cacheScope,literalOnly,callback)
                                    ?: if(literalOnly)assistant.sendLiteralChatMessage(destination.provider,destination.model,endpoint,prompt,callback)
                                    else assistant.sendChatMessage(destination.provider,destination.model,endpoint,
                                        history,prompt,media=prepared,cacheScope=cacheScope,allowPublicRefusal=soloPublicRefusal,onEvent=callback)
                            }.also { returned=true }
                        } catch(refusal:AiPublicRefusalReply){
                            if(!soloPublicRefusal)throw refusal
                            // It is a verified provider reply; settle its normal
                            // receipts and still honor Stop before publishing.
                            returned=true
                            publicRefusal=refusal
                            refusal.publicText
                        } finally {
                            channel.close()
                            try { collector.join() } finally {
                                // No non-cancellable join. A stopped provider's UI channel
                                // is cancelled; reconcile its bounded actual receipts once.
                                arrivals.drain().forEach(::recordLive)
                                usage=arrivals.totalUsage()
                                comparedUsage.add(AiAgentUsage(if(returned&&!providerStopRequested)"Chat request" else "Chat request · interrupted",
                                    destination.id,destination.modelLabel,arrivals.lastReportedUsage(),inputEstimate))
                                stopTransportChild=null
                            }
                        }
                        // A final provider body may have returned just before Stop,
                        // while the collector was settling. Do not publish it as a
                        // completed response if the user cancelled before commit.
                        if(providerStopRequested)throw AiRequestCancelledException()
                        publicRefusal?.let{throw it}
                        response
                    }
                }
                // A standalone prompt with Thinking explicitly selected still
                // has no tools or history. Only its one opt-in guidance is sent.
                if(standalonePrompt)return displayPublicRefusal(soloPublicRefusal){ask(task)}
                return displayPublicRefusal(soloPublicRefusal) { toolTurn(task, tools, label, host, { title, body, action ->
                    typing.reset(); streamedText = ""
                    activityStatus = title
                    gate.review(title, body, action)
                }, { item ->
                    host?.history?.invoke("Chat · "+item.kind.name+" · "+item.detail+" · "+if (item.succeeded) "done" else "failed")
                    recordLive(item)
                    activityEvents = (activityEvents + if (item.kind == ActivityKind.COMMAND) item.detail else item.kind.label).takeLast(8)
                },
                    directives = (destination.cli == null && destination.provider in setOf(AiProvider.QWEN,AiProvider.DEEPSEEK)),
                    readOnlyReason = if (comparisonRole != null) "Comparison agents are limited to read-only tools." else null,
                    recordPolicy = { event ->
                        recordLive(event)
                        activityEvents = (activityEvents + event.detail).takeLast(8)
                        host?.history?.invoke("Chat policy · " + event.operationLabel + " · " + event.detail)
                    },
                    permissions = permissions, progress = { status ->
                    typing.reset()
                    streamedText = ""
                    activityStatus = status
                }, requiredCurrentRequest=requiredTask,resultScopeCurrent=::resultScopeCurrent,
                    askQuestions=team.isEmpty()&&comparisonRole==null,
                    remindPublicApproach=thinkingForTurn&&!readOnly&&team.isEmpty()&&comparisonRole==null&&destination.cli==null,ask=ask) }
            }
            val teamReplies = mutableMapOf<ChatAgent,String>()
            val teamPlanStatuses = mutableMapOf<ChatAgent,ChatPlanStatus>()
            val comparison = if (team.isEmpty()) reply(selected, baseUrl, question, true) else {
                activityStatus = "Comparing " + team.size + " agents"
                try {
                    compareAgentsWithEvidence(team, { changed ->
                        agentProgress = changed
                        agentLedger?.comparisonProgress(changed)
                        activityEvents = changed.map(ComparisonAgentProgress::wireLine)
                    },parallel = deviceComparisonWorkerLimit(context,if(pocketLowMemoryEnabled(preferences,activeWorkspaceId)||experienceProfileLow(AstraExperienceStore.read(context).profile))1 else ui.parallelComparisonLimit)) { worker ->
                        val independent="Respond independently as "+worker.role+". Inspect read-only. Propose changes without applying them, running commands or delegating.\n"
                        val raw=reply(worker.route,worker.baseUrl,independent+question,false,worker.role,independent+requiredQuestion)
                        val result=if(readOnly)parseChatPlanReply(raw,priorPlan?.id)else null
                        if(result!=null)teamPlanStatuses[worker]=result.status
                        (result?.text?:raw).also{teamReplies[worker]=it}
                    }
                } finally {
                    agentLedger?.finishComparison()
                }
            }

            val rawResponse = if (synthesize && teamReplies.size >= 2 && selected.cli == null &&
                selected.model.isNotBlank() && runCatching { assistant.isConfigured(selected.provider) }.getOrDefault(false)) {
                val excerpt = comparisonReviewExcerpt(safePrompt,team.mapNotNull { worker ->
                    teamReplies[worker]?.let { worker.role + " · " + worker.label to it }
                })
                val target = "${selected.label} · ${selected.modelLabel}"
                val reviewedDestination=customEndpointStillMatches(selected,baseUrl)&&customCredentialStillMatches(selected,baseUrl)&&!chatRouteEndpointReviewRequired(preferences,thread.id,selected)
                val approved = reviewedDestination&&gate.review("Share comparison excerpts with $target?",
                    "This is a separate provider request. The selected model will see exactly the excerpt below.\n\n$excerpt",
                    "Run consensus review")
                if (!reviewedDestination) comparison + "\n\nConsensus review skipped because the custom provider destination changed; review it before sharing." else if (!approved) comparison else {
                    activityStatus = "Reviewing model agreement"
                    try {
                        check(customEndpointStillMatches(selected,baseUrl)&&customCredentialStillMatches(selected,baseUrl)&&!chatRouteEndpointReviewRequired(preferences,thread.id,selected)){"Custom consensus destination or credential changed. Review before sharing."}
                        val review = reviewComparison(assistant,selected,baseUrl,excerpt) { comparedUsage.add(it) }
                        comparison + "\n\n## Consensus review\n\n" + review
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        comparison + "\n\nConsensus review did not complete. The individual replies above are retained."
                    }
                }
            } else comparison
            val planResult=if(!readOnly)null else if(team.isEmpty())parseChatPlanReply(rawResponse,priorPlan?.id)else{
                val status=when{
                    teamPlanStatuses.size==team.size&&teamPlanStatuses.values.all{it==ChatPlanStatus.Complete}->ChatPlanStatus.Complete
                    priorPlan!=null&&teamPlanStatuses.size==team.size&&teamPlanStatuses.values.all{it==ChatPlanStatus.Retained}->ChatPlanStatus.Retained
                    else->ChatPlanStatus.Pending
                }
                ChatPlanReply(rawResponse,status)
            }
            val approach=if(thinkingForTurn&&!readOnly&&team.isEmpty())ChatApproachProtocol.extract(rawResponse)else null
            val response=planResult?.text?:approach?.answer?:rawResponse
            val verifiedPlanReceipt=planResult?.let{chatPlanReceipt(it.status,priorPlan?.id)}
            val comparisonReplies = team.mapNotNull { worker ->
                teamReplies[worker]?.let { AiComparisonReply(worker.role + " · " + worker.label, it) }
            }
            val assistantMessage=commitChatMessage(
                onCommitStarted={
                    committingReply=true
                    activityStatus="Saving response…"
                },
                persist={
                    conversationStore.appendMessage(
                        threadId = thread.id,
                        role = AiConversationRole.ASSISTANT,
                        content = response,
                        usage = usage,
                        agentUsage = comparedUsage.toList(),
                        comparisonReplies = comparisonReplies,
                        contextReceipt = AiContextReceipt(contextLayers.recent,contextLayers.decisions,contextLayers.architecture,contextLayers.archived,
                            continuation.takeIf { includedFollowUp }, attached.count { it.kind == "text" },
                            if (team.isEmpty()) prepared.size else 0, readOnly, contextReferences),
                        activity = completed.toList() + (if (team.isEmpty()) emptyList() else agentProgress.map {
                            MessageActivity(ActivityKind.TASK, it.wireLine(),
                                succeeded = it.stage == ComparisonAgentStage.Replied, operationLabel = "Comparison agent")
                        }) + listOfNotNull(approach?.receipt) + listOfNotNull(verifiedPlanReceipt),
                        providerId = actualId,
                        modelId = actualModel,
                        durationMillis = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                        estimatedInputTokens = estimatedIn,
                    )
                },
                publish={saved->
                    // The durable write and its local publication must not be separated
                    // by a cancellable dispatcher return. Stop cannot turn a saved
                    // result into an interrupted notice or restore its answered draft.
                    responseCommitted=true
                    recordingThread=null
                    // Transfer the existing response slot to the durable message in
                    // one Compose snapshot. The lazy list never sees the new saved
                    // item alongside the old live item, even during redraw.
                    androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                        // A local completion/decline or a provider's final body can
                        // differ from the last streamed preview. Never render its
                        // stale blocks as though they were the saved answer.
                        if(typing.raw!=saved.content)typing.reset()
                        typing.raw=saved.content
                        typing.finalId=saved.id
                        streamedText=""
                        activityStatus="Response complete"
                        finishingReplyId=saved.id
                        committingReply=false
                        replySlots=replySlots.finish(saved.id)
                        messages=publishChatMessage(messages,saved)
                    }
                    drafts.attachments.remove(thread.id)
                    if(shouldReadVoiceConversation(voiceConversation,voiceForeground,voiceConversationThread,thread.id,voiceDictating))
                        queuedVoice=saved
                    contextReceipt=ChatContextReceipt(workspaceId,thread.id,saved.id,contextLayers,
                        continuation.takeIf{includedFollowUp},attached.count{it.kind=="text"},
                        if(team.isEmpty())prepared.size else 0,readOnly,contextReferences)
                    if(!standalonePrompt)explicitlyPickedSkillIds=explicitlyPickedSkillIds-pickedForTurn
                }
            )
            if (comparisonReplies.size >= 2) {
                val excerpts = withContext(Dispatchers.Default) {
                    comparisonReplies.map { reviewedComparisonReply(it.label,it.response) }
                }
                comparisonReceipt = ChatComparisonReceipt(workspaceId, thread.id, assistantMessage.id, excerpts)
            }
            currentThread = withContext(Dispatchers.IO) { conversationStore.getThread(thread.id) } ?: thread
            refreshHistory()
        }

        try {
            val turn=prepareChatTurn() ?: return
            dispatchPreparedChatTurn(turn)
        } catch (cancelled: AiRequestCancelledException) {
            if(!responseCommitted){
                updateDraft(originalDraft)
                typing.reset(); streamedText = ""
                chatError = cancelled.message ?: "The AI request was cancelled."
                activityStatus = "Request cancelled"
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if(!responseCommitted){
                updateDraft(originalDraft)
                typing.reset(); streamedText = ""
                activityStatus = if (local != null) "Reply detached. The CLI may still finish in Termux." else "Stopped"
            }
            throw cancelled
        } catch (error: Exception) {
            if(responseCommitted){
                chatError="Reply saved. Conversation details could not refresh; reopen the conversation."
            }else{
                updateDraft(originalDraft)
                typing.reset(); streamedText = ""
                chatError = error.message ?: "The AI request did not complete."
                activityStatus = "Request failed"
            }
        } finally {
            try {
                // Keep completed actions visible even when the next model response fails or is stopped.
                // Snapshot on the caller's dispatcher; the local database write must not read mutable
                // Compose lists while cancellation is unwinding the live collector.
                val observedActions=completed.toList()
                val observedUsage=usage
                val observedAgents=comparedUsage.toList()
                recordingThread?.takeIf { observedActions.isNotEmpty() || observedAgents.isNotEmpty() || observedUsage!=null }?.let { id ->
                    committingReply=true
                    withContext(kotlinx.coroutines.NonCancellable) {
                        runCatching {
                            val partial = withContext(Dispatchers.IO) {
                                conversationStore.appendMessage(id, AiConversationRole.ASSISTANT,
                                    INTERRUPTED_USAGE_NOTICE, activity = observedActions,
                                    usage=observedUsage,agentUsage=observedAgents,estimatedInputTokens=estimatedIn,
                                    durationMillis=(System.currentTimeMillis()-startedAt).coerceAtLeast(0L),
                                    providerId = actualId, modelId = actualModel)
                            }
                            if (currentThread?.id == id) {
                                // Interrupted receipts also become the sole response
                                // item; do not publish beside a still-active live card.
                                androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                                    replySlots=replySlots.finish(partial.id)
                                    finishingReplyId=partial.id
                                    messages=publishChatMessage(messages,partial)
                                }
                            }
                        }.onFailure { chatError = "Could not save the completed actions. Check the project files." }
                    }
                }
            } finally {
                // Even a failed/cancelled receipt persistence or dispatcher return must not
                // strand a disabled composer or a stale inline activity indicator.
                liveActions.clear()
                reasoningPreviews=emptyList()
                pendingUserText=null
                replySlots=replySlots.stop()
                finishingReplyId=null
                committingReply=false
                stopTransportChild=null
                providerStopRequested=false
                // The operation owner remains occupied until its final cleanup
                // completes. Keep the composer visibly unavailable during that
                // interval instead of showing an enabled Send which cannot run.
                val previousStatus=activityStatus
                try {
                    if (prepared.isNotEmpty()) {
                        committingReply=true
                        activityStatus="Cleaning up attachments…"
                        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                            assistant.releaseMedia(prepared)
                        }
                    }
                } finally {
                    activityStatus=previousStatus
                    committingReply=false
                    isSending=false
                }
            }
        }
    }

    // Both the explicit composer button and a consumed Home request use
    // this exact permission/attachment-consent/operation-owner path.
    fun requestComposerSend(){
        if(!isSending&&!operationOwner.isBusy&&!opening&&!savingRoom&&!deletingThread){
            showAttachmentTray = false
            val (command,arguments)=chatSlashParts(draft)
            val localError=localChatCommandDraftError(command,arguments,files.isNotEmpty())
            if(localError!=null){
                chatError=localError
                historyFocus.clearFocus(force=true)
                historyKeyboard?.hide()
            }else {
                // Submitting the composer finishes text entry. On small screens
                // the IME can otherwise pan the route bar out of view while
                // a reply streams, or overlap the attachment consent dialog.
                historyFocus.clearFocus(force=true)
                historyKeyboard?.hide()
                if(files.isNotEmpty()) confirmingFiles = true
                else { followReplies=true;startChatOperation { sendCurrentMessage() } }
            }
        }
    }
    LaunchedEffect(homeSendRequest,homeSendVisible,opening){
        val request=homeSendRequest?:return@LaunchedEffect
        if(opening&&homeSendVisible)return@LaunchedEffect
        // Claim before invoking even a suspending preflight. No recomposition,
        // failed provider connection, interrupted send, or reopening can replay.
        if(!request.claim())return@LaunchedEffect
        onHomeSendConsumed(request)
        if(!homeSendVisible)return@LaunchedEffect
        val currentBase=if(route.cli==null)preferences.getString("base_url_"+route.provider.id,"").orEmpty()else ""
        if(!request.matches(activeWorkspaceId,currentThread?.id,drafts,route,currentBase,planning)||
            preferences.getString("active_ai_thread_"+activeWorkspaceId,null)!=request.thread||
            preferences.getBoolean(planKey,false)!=request.planning||
            permissions!=request.permissions||ChatPermissions.read(preferences,activeWorkspaceId)!=request.permissions||
            preferences.getStringSet(toolKey,null)?.toSet()!=request.tools||
            ChatRoute.read(preferences,request.thread)!=request.route||
            isSending||operationOwner.isBusy||savingRoom||deletingThread){
            chatError="The conversation or model changed. Review your Home draft before sending."
            return@LaunchedEffect
        }
        if(request.needsReview||workers.isNotEmpty()||roomNeedsReview){
            chatError="Review your retained draft or saved model team before sending."
            return@LaunchedEffect
        }
        requestComposerSend()
    }

    /** Exactly one local room write at a time in this chat. A recreated screen
     * may submit a newer revision; a late worker cannot publish an older team. */
    fun persistRoomSelection(id:String,agents:List<ChatAgent>?,synthesize:Boolean){
        savingRoom=true
        val generation=threadGeneration
        scope.launch(Dispatchers.Main.immediate) {
            var pending:RoomTeamSelection?=null
            try {
                val selection=roomTeams.beginSelection(preferences,id)
                pending=selection
                val committed=withContext(Dispatchers.IO){
                    check(conversationStore.getThread(id)?.workspaceId==activeWorkspaceId){
                        "Conversation no longer exists."
                    }
                    roomTeams.finishSelection(preferences,selection,agents,synthesize)
                }
                if(!committed&&currentThread?.id==id&&threadGeneration==generation&&latestComparisonWorkspace==activeWorkspaceId){
                    rememberRoomTeam=false
                    roomNeedsReview=true
                    chatError="Room team changed while saving. Review the team or choose one model."
                }
            }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
            catch(_:Exception){
                if(currentThread?.id==id&&threadGeneration==generation&&latestComparisonWorkspace==activeWorkspaceId){
                    rememberRoomTeam=false
                    chatError=if(agents==null)"The saved room is disabled, but its previous record could not be removed."
                        else "Room team could not be saved; this selection is temporary."
                }
            }finally{
                pending?.let{roomTeams.abandonSelection(preferences,it)}
                savingRoom=false
            }
        }
    }

    fun selectRoute(chosen: ChatRoute) {
        if (isSending || opening || savingRoom || deletingThread) return
        showProviders = false
        val reviewed=runCatching{chosen.withReviewedEndpoint(preferences)}.getOrElse{
            chatError="Review the custom provider HTTPS endpoint before selecting this model."
            return
        }
        route = reviewed
        route.persist(preferences, currentThread?.id)
        showKeyDialog = false
        showModelSheet = false
        workers = emptyList()
        offerSynthesis = false
        rememberRoomTeam = false
        roomNeedsReview = false
        currentThread?.id?.let { id ->
            persistRoomSelection(id,null,false)
        }
        chatError = null
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isSending && !savingRoom && !deletingThread,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.fillMaxHeight().fillMaxWidth(0.88f),
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                drawerContentColor = MaterialTheme.colorScheme.onSurface,
                windowInsets = WindowInsets(0, 0, 0, 0),
            ) {
                HistoryDrawer(
                    threads = history,
                    currentThreadId = currentThread?.id,
                    search = historySearch,
                    loading = historyLoading,
                    filter=inboxes.historyFilter,mutating=inboxes.historyMutating,notice=inboxes.historyNotice,
                    onFilter={choice->if(inboxes.historyFilter!=choice){inboxes.historyFilter=choice;inboxes.historyNotice="";history=emptyList();historyLoading=true}},
                    onPin={item->organizeThread(item,pin=!item.pinned)},
                    onArchive={item->organizeThread(item,archive=!item.archived)},
                    onDraftInbox={inboxes.showDraftInbox=true;inboxes.draftInboxNotice="";inboxes.draftInboxRevision++},
                    onReviewInbox={inboxes.showReviewInbox=true;inboxes.reviewInboxNotice="";inboxes.reviewInboxRevision++},
                    onSearch = { value -> val next=value.take(200);if(historySearch!=next){historySearch=next;inboxes.historyNotice="";history=emptyList();historyLoading=true} },
                    onNew = { createNewConversation() },
                    onClose = { scope.launch { drawerState.close() } },
                    onOpen = { thread -> scope.launch { openThread(thread) } },
                    onRename = { thread ->
                        renameTarget = thread
                        renameValue = thread.title
                        showRenameDialog = true
                    },
                    onDelete = { deleteTarget = it },
                    onExport = onExport,
                    draftRecovery = disk.enabled,
                    recoveryError = disk.failed,
                    onDraftRecovery = { disk.enable(it, drafts.current, draft) },
                )
            }
        },
    ) {
        AstraScreenDesign(design) { Column(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
            Box {
                ChatBar(
                    provider = if (compare) "Team" else route.label,
                    model = if (compare) "${workers.size} agents" else displayModelLabel,
                    enabled = !isSending && !opening && !savingRoom && !deletingThread,
                    notices = messages.lastOrNull { it.activity.isNotEmpty() }?.id?.let { it != seen } == true,
                    history = ::openHistoryDrawer,
                    search = { lookup = false },
                    inbox = { seen = messages.lastOrNull { it.activity.isNotEmpty() }?.id; lookup = true },
                    connection = { openConnectionPicker() }, settings = { showPermissions = true }, browser = { context.openBrowser() }, close = onClose,
                    providers = { openProvidersPicker() }, models = { openModelsPicker() },
                    newChat = ::createNewConversation,
                    actions = ::openChatActions,
                    design = design,
                    onDesignShortcut=onDesignShortcut,
                )
            }
            if(savingRoom||deletingThread)Text(if(deletingThread)"Deleting conversation…" else "Saving room configuration…",
                Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=3.dp).testTag("chat-room-saving"),
                style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(access!=null&&boundAccess==null)Text("Project access unavailable · open the active project",
                Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=3.dp).testTag("chat-project-scope-unavailable"),
                style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            boundAccess?.workspaceLabel?.let { project ->
                Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=2.dp).chatPane(10)
                    .testTag("chat-active-project").padding(horizontal=8.dp,vertical=4.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.FolderOpen,null,Modifier.size(16.dp),tint=MaterialTheme.colorScheme.secondary)
                    Text("Project · "+project,Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(if (enabledTools.none{it in setOf(ChatTool.LIST,ChatTool.READ,ChatTool.FIND,ChatTool.CREATE,ChatTool.WRITE,
                            ChatTool.MOVE,ChatTool.DELETE,ChatTool.MANIFESTS,ChatTool.EDITOR,ChatTool.REPLACE,ChatTool.INSPECT,ChatTool.TERMINAL)})"Tools off"
                        else when(permissions.level){
                            AccessLevel.MODERATE->"Ask first"
                            AccessLevel.FULL->"Full Access"
                            AccessLevel.CUSTOM->"Custom access"
                        },
                        style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("chat-message-list"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy((design.spacing.gap + 2).dp),
            ) {
                if (renderedWelcome) {
                    item(key="chat-welcome") {
                        Column(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=14.dp).chatPane(22)
                            .padding(horizontal=16.dp,vertical=18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(50.dp).chatPane(14,true),contentAlignment=Alignment.Center){
                                AstraMark(Modifier.size(30.dp))
                            }
                            Text("What’s on your mind?", style = MaterialTheme.typography.titleLarge,
                                textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                            Text("Ask a question or work with your project.",style=MaterialTheme.typography.bodyMedium,
                                color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                            OutlinedButton(onClick=::openChatActions,enabled=!opening,
                                modifier=Modifier.heightIn(min=48.dp).testTag("chat-actions")) {
                                Icon(Icons.Outlined.Tune,null,Modifier.size(17.dp));Spacer(Modifier.width(6.dp));Text("Open chat controls")
                            }
                        }
                    }
                }
                items(renderedMessages, key = { renderedReplySlots.keyFor(it.id) }) { message ->
                    ChatMessageItem(
                        message = message,
                        latest = !isSending && message.id == messages.lastOrNull()?.id,
                        finishing = renderedFinishing==message.id,
                        showTokens = ui.chatTokens,
                        openFile = boundAccess?.openFile?.takeUnless { isSending || opening }?.let {
                            { path->
                                val open=currentProjectUiAccess()?.openFile
                                if(!isSending&&!opening&&currentThread?.id==message.threadId&&messages.any{it.id==message.id}&&open!=null)
                                    open(path)
                                else chatError="Open the original project and conversation to view this file."
                            }
                        },
                        typing = typing.takeIf { it.finalId == message.id },
                        providerName = message.providerId?.let {
                            when (it) {
                                "team" -> "Team"
                                "web-qwen", "qwen-local" -> "Qwen (legacy)"
                                "web-deepseek", "deepseek-local" -> "DeepSeek (legacy)"
                                else -> ChatRoute.cli(it)?.title ?: AiProvider.fromId(it).displayName
                            }
                        } ?: "AstraCode",
                        onCopy = {
                            clipboard.setText(AnnotatedString(message.displayText()))
                            chatError = "Message copied."
                        },
                        onShare = { shareText(context, message.displayText()) },
                        onReadOffline = { offlineVoice.read(message.displayText()) },
                        onAnswerQuestion = if(!isSending&&!opening&&!message.inherited&&
                            message.role==AiConversationRole.ASSISTANT&&message.id==messages.lastOrNull()?.id) ({ answer ->
                            // A stale choice may not write into a different workspace or thread.
                            if(isSending||opening||latestComparisonWorkspace!=activeWorkspaceId||
                                currentThread?.id!=message.threadId||drafts.current!=message.threadId||
                                messages.lastOrNull()?.id!=message.id||(access!=null&&currentProjectUiAccess()==null)){
                                chatError="Open the original conversation before answering."
                                false
                            }else{
                                val next=appendChatQuestionAnswer(draft,answer)
                                if(next==null){
                                    chatError="The answer would exceed the draft limit. Shorten the draft first."
                                    false
                                }else{if(next!=draft)updateDraft(next);true}
                            }
                        })else null,
                        onFollowUp = if(!isSending&&!opening&&message.role==AiConversationRole.ASSISTANT) ({pendingFollowUp=message}) else null,
                        onInspectContext = if(contextReceipt?.let { it.workspaceId==activeWorkspaceId&&it.threadId==message.threadId&&it.replyId==message.id }==true) ({showContextInspector=true}) else null,
                        review = onReviewCommand?.takeIf { !message.inherited && !planning && !isSending && !opening &&
                            (access==null||boundAccess!=null) }?.let { open ->
                            { code ->
                                val host = currentProjectUiAccess()
                                val commandWorkspace=activeWorkspaceId
                                val commandThread=message.threadId
                                val commandGeneration=threadGeneration
                                fun currentCommandScope()=latestComparisonWorkspace==commandWorkspace&&
                                    currentThread?.id==commandThread&&threadGeneration==commandGeneration&&messages.any{it.id==message.id}
                                when {
                                    isSending||opening||!currentCommandScope()->chatError="Open the original conversation before reviewing this command."
                                    host == null && access==null&&latestAccess==null -> open(message, code)
                                    host == null -> chatError="Project changed. Open the original project before reviewing this command."
                                    ChatTool.TERMINAL !in enabledTools -> chatError = "Enable terminal requests in Tools first."
                                    else -> startChatOperation {
                                        if(isSending||opening||!currentCommandScope())return@startChatOperation
                                        isSending = true
                                        activityStatus = "Review command"
                                        val reviewedPermissions=permissions
                                        try {
                                            if (permissions.automatic(Grant.COMMAND) || gate.review("Run in terminal",
                                                "Folder: " + host.directory + "\nCommands may change files or use the network.\n\n" + code,
                                                "Allow once")) {
                                                val current=requireNotNull(currentProjectUiAccess(host)){
                                                    "Project changed. Review the command again."
                                                }
                                                check(currentCommandScope()&&!planning&&ChatTool.TERMINAL in enabledTools&&
                                                    permissions==reviewedPermissions&&ChatPermissions.read(preferences,commandWorkspace)==reviewedPermissions){
                                                    "Conversation, workspace or terminal permission changed. Review the command again."
                                                }
                                                activityStatus = "Running command"
                                                val changes = mutableListOf<MessageActivity>()
                                                val output = current.command?.invoke(code) { changes += it }
                                                    ?: current.execute(ToolCall(ChatTool.TERMINAL, code))
                                                if(currentCommandScope()&&currentProjectUiAccess(current)!=null)
                                                    commandReport=ScopedChatCommandReceipt(commandWorkspace,commandThread,message.id,
                                                        current.workspaceId,current.directory,output.take(12000))
                                                val event = MessageActivity(ActivityKind.COMMAND,
                                                    code.substringBefore(' ').substringBefore('\n').take(32),
                                                    succeeded = output.startsWith("Exit 0\n")).safe()
                                                withContext(Dispatchers.IO) {
                                                    conversationStore.addActivity(message.threadId, message.id, listOf(event) + changes)
                                                }
                                                if(currentCommandScope())messages = messages.map { if (it.id == message.id) it.copy(activity = it.activity + event + changes) else it }
                                            }
                                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                        catch (e: Exception) { chatError = e.message ?: "Command failed" }
                                        finally { isSending = false; activityStatus = "" }
                                    }
                                }
                            }
                        },
                        onEdit = {
                            if (!isSending) {
                                updateDraft(message.content)
                                chatError = "Editing a copy. Send to add a new turn."
                            }
                        },
                        onDelete = {
                            if (!isSending) deleting = message
                        },
                        onBranch = { branchConversation(message) },
                        onSaveTask = {
                            scope.launch {
                                try {
                                    val task = withContext(Dispatchers.IO) {
                                        conversationStore.saveWorkspaceTask(activeWorkspaceId, message.content)
                                    }
                                    newlySavedTask=task
                                    taskRevision++
                                    showWorkspaceTasks = true
                                    if (message.content.length > task.body.length && message.content.length > 6_000)
                                        chatError = "Saved a shortened task (up to 6,000 characters)."
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    chatError = error.message ?: "Couldn’t save the task."
                                }
                            }
                        },
                    )
                }
                if(renderedPendingUser!=null) item(key="pending-user-message"){
                    PendingChatUserBubble(renderedPendingUser)
                }
                if(renderedReplyKey!=null) item(key=renderedReplyKey){
                    val rawPreview=streamedText.take(1300)
                    val protocolDraft=ChatProtocol.hasRequest(rawPreview)
                    LiveAssistantReplyCard(
                        modelLabel=if(compare)"Team • ${workers.size} agents" else displayModelLabel,
                        typing=typing,streamStarted=streamedText.isNotBlank(),
                        protocolDraft=protocolDraft,
                        codeDraft=typing.blocks.lastOrNull()?.language!=null||
                            (protocolDraft&&listOf("CREATE","WRITE","REPLACE").any{it in rawPreview}),
                        status=activityStatus,waitingForPermission=gate.pending!=null,
                        allowMotion=allowDecorativeMotion,actions=liveActions.toList(),
                        eventLabels=activityEvents,usage=usage,agentProgress=agentProgress,
                        reasoningPreview=reasoningPreviews,
                    )
                }
                if(renderedLocalStatus) item(key="local-chat-operation"){
                    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=5.dp).chatPane(14).padding(10.dp)){
                        InlineReplyStatus(if(gate.pending!=null)"Waiting for permission" else activityStatus.ifBlank{"Working locally…"},running=gate.pending==null,
                            allowMotion=allowDecorativeMotion)
                    }
                }
                item(key="chat-list-end"){Spacer(Modifier.height(1.dp))}
            }
            if(inboxes.pendingReviewJump==null&&(isSending||!followReplies)&&renderedCount>1&&!renderedWelcome)ChatFollowControl(followReplies){followReplies=!followReplies}

            if (voiceConversation) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),verticalAlignment = Alignment.CenterVertically) {
                Text("Voice conversation · dictate, review and send",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                TextButton(onClick = { voiceConversation = false; queuedVoice = null; offlineVoice.stop() }) { Text("End") }
            }
            if (voiceStatus.message.isNotBlank()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(voiceStatus.message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(offlineVoice::stop) { Text(if (voiceStatus.reading) "Stop voice" else "Dismiss voice notice") }
                }
            }
            chatError?.let { message ->
                val noticeScroll = remember(message) { androidx.compose.foundation.ScrollState(0) }
                Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).heightIn(max = 130.dp)
                            .verticalScroll(noticeScroll).padding(10.dp)) {
                            Text(message, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall)
                            if (activityStatus == "Request failed") diagnosticAdvice(message)?.let { advice ->
                                Text("Suggested check: " + advice, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        IconButton({ chatError = null }) { Icon(Icons.Filled.Close, "Dismiss chat notice") }
                    }
                }
            }

            if (showAttachmentTray) {
                Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickChip("Attach files", Icons.Filled.Description, onClick = ::pickFiles)
                    if(boundAccess?.excerptStorage!=null) QuickChip("Project excerpt",Icons.Filled.Code,modifier=Modifier.testTag("chat-project-excerpt-open")) {
                        showAttachmentTray=false
                        if(currentProjectUiAccess()?.excerptStorage!=null)showProjectExcerpt=true
                    }
                    if (boundShelf != null) QuickChip("Skills", Icons.Filled.AutoAwesome) {
                        showAttachmentTray = false
                        if(currentProjectShelf(boundShelf))showSkills = true
                    }
                    QuickChip("Dictate", Icons.Filled.Mic) {
                        showAttachmentTray = false
                        dictate()
                    }
                    QuickChip("Commands", Icons.Filled.Code) { showAttachmentTray = false; updateDraft("/" + draft) }
                }
            }
            if (slashSuggestions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .horizontalScroll(androidx.compose.foundation.rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    slashSuggestions.forEach { command ->
                        QuickChip(
                            label = command.name,
                            modifier = Modifier.testTag("ai-slash-" + command.name.removePrefix("/")),
                        ) {
                            updateDraft(command.name + " ")
                        }
                    }
                }
            }
            if (files.isNotEmpty()) AttachmentStrip(files,!isSending && !opening) {
                drafts.attachments[drafts.current] = files - it
            }
            if (confirmingFiles) AttachmentConsent(files,route,workers,{ confirmingFiles = false }) {
                confirmingFiles = false
                followReplies=true
                startChatOperation { sendCurrentMessage() }
            }
            if (planning) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),verticalAlignment = Alignment.CenterVertically) {
                    Text(if(completedPlan!=null)"Plan complete · Read only"else "Plan mode · Read only",
                        Modifier.weight(1f).testTag("chat-plan-status"),color = MaterialTheme.colorScheme.onSurfaceVariant,fontSize = 13.sp)
                    if (draft.isBlank() && files.isEmpty() && completedPlan!=null)
                        TextButton({
                            val current=completedChatPlan(messages,currentThread?.id)
                            if(current==null||current.id!=completedPlan.id||!planning||isSending||opening||draft.isNotBlank()||
                                drafts.attachments[drafts.current].orEmpty().isNotEmpty()){
                                chatError="The completed plan changed. Review it first."
                            }else{
                                val implementation=implementationPlanDraft(current,currentProjectUiAccess()!=null&&ChatTool.RECALL in enabledTools)
                                if(implementation==null)chatError="Enable chat recall or shorten the plan before drafting implementation."
                                else{
                                    updateDraft(implementation)
                                    setPlanMode(false)
                                }
                            }
                        },enabled = !isSending && !opening) { Text("Draft implementation") }
                }
            }
            ChatComposer(
                onMission = boundAccess?.develop?.takeUnless { planning }?.let {
                    {
                        if (files.isNotEmpty()) chatError = "Remove attachments before opening a mission."
                        else if(chatRouteEndpointReviewRequired(preferences,currentThread?.id,route)){
                            chatError="Review this custom provider and exact model before opening a mission."
                            openModelsPicker()
                        }else {
                            val start=currentProjectUiAccess()?.develop
                            if(start==null)chatError="Project changed. Open the active project first."
                            else{route.persist(preferences,currentThread?.id);start(draft)}
                        }
                    }
                },
                planning = planning,
                togglePlan = { setPlanMode(!planning) },
                thinkingAvailability=thinkingAvailability,
                thinkingSelected=thinkingModeSelected,
                toggleThinking={
                    val currentBase=if(route.cli==null)preferences.getString("base_url_"+route.provider.id,"").orEmpty()else ""
                    if(!isSending&&!opening&&!operationOwner.isBusy&&!savingRoom&&!deletingThread&&
                        thinkingAvailability.canToggle&&chatThinkingPreferenceKey(route,currentBase)==thinkingKey){
                        thinkingRequested=!thinkingModeSelected
                        preferences.edit().putBoolean(thinkingKey,thinkingRequested).apply()
                    }
                },
                value = draft,
                enabled = !isSending && !opening && !savingRoom && !deletingThread,
                onValueChange = ::updateDraft,
                onAttach = { showAttachmentTray = !showAttachmentTray },
                hasFiles = files.isNotEmpty(),
                onVoice = ::dictate,
                onTerminal = boundAccess?.openTerminal?.takeUnless { planning }?.let {
                    {
                        if(!isSending&&!opening&&!planning){
                            val terminal=currentProjectUiAccess()?.openTerminal
                            if(terminal!=null)terminal() else chatError="Open the active project before using its terminal."
                        }
                    }
                },
                onActions = { showTools = true },
                permissionLabel = permissions.level.label,
                onPermissions = { showPermissions = true },
                scopeLabel = draftScope.label,
                onContextScope = {
                    historyFocus.clearFocus(force=true)
                    historyKeyboard?.hide()
                    showContextInspector=true
                },
                onFindMessages = { lookup=false },
                onPromptRecipes={showPromptRecipes=true},
                toolsEnabled = enabledTools.isNotEmpty(),
                onAgents = { if(!savingRoom&&!deletingThread)showTeam = true },
                onSend = ::requestComposerSend,
                onStop = {
                    // A stale touch from the previous frame must not cancel an already
                    // returned reply's SQLite commit or its local history publication.
                    if(isSending&&!committingReply&&finishingReplyId==null&&!providerStopRequested){
                        val stop=stopTransportChild
                        if(stop!=null){
                            providerStopRequested=true
                            activityStatus="Stopping response…"
                            try{assistant.cancelActiveRequests()}finally{stop()}
                        }else{
                            try{assistant.cancelActiveRequests()}finally{operationOwner.cancel()}
                        }
                    }
                },
                sending = isSending&&!committingReply&&finishingReplyId==null&&!providerStopRequested,
            )
        } }
    }

    if(showProjectExcerpt) boundAccess?.excerptStorage?.let { sourceStorage ->
        fun excerptScopeCurrent()=currentProjectUiAccess()?.excerptStorage===sourceStorage
        ChatProjectExcerptDialog(sourceStorage,draft,!isSending&&!opening,close={showProjectExcerpt=false},
            scopeCurrent=::excerptScopeCurrent,insert={excerpt->
            val next=if(!isSending&&!opening&&excerptScopeCurrent())appendChatRecipe(draft,excerpt)else null
            if(next==null)false else{updateDraft(next);showProjectExcerpt=false;chatError="Saved source excerpt inserted into draft. Nothing was sent.";true}
        })
    }
    if(showPromptRecipes)ChatPromptRecipesDialog(promptRecipeStore,draft,!isSending&&!opening,close={showPromptRecipes=false},insert={expanded->
        val next=if(!isSending&&!opening)appendChatRecipe(draft,expanded)else null
        if(next==null)false else {updateDraft(next);showPromptRecipes=false;chatError="Recipe inserted as an editable draft. Nothing was sent.";true}
    })
    if(inboxes.showDraftInbox)ChatDraftInboxDialog(inboxes.draftInboxState,inboxes.draftInboxLoading||inboxes.draftInboxMutating,inboxes.draftInboxNotice,
        close={inboxes.showDraftInbox=false},refresh={inboxes.draftInboxRevision++},resume=::resumeInboxDraft,discard=::discardInboxDraft)
    if(inboxes.showReviewInbox)ChatReviewInboxDialog(inboxes.reviewInboxState,inboxes.reviewInboxLoading||inboxes.reviewInboxMutating,inboxes.reviewInboxNotice,
        close={inboxes.showReviewInbox=false},refresh={inboxes.reviewInboxRevision++},open=::openInboxReview,acknowledge=::acknowledgeInboxReview)
    if (showDesigner) AstraUiDesigner(designs) { showDesigner = false }
    gate.pending?.let { review ->
        LaunchedEffect(review){historyFocus.clearFocus(force=true);historyKeyboard?.hide()}
        androidx.compose.runtime.key(review){ReviewTool(review)}
    }
    LaunchedEffect(activeWorkspaceId, currentThread?.id, messages.lastOrNull()?.id) {
        val workspace = activeWorkspaceId
        val thread = currentThread?.id
        if (thread == null) {
            comparisonReceipt = null
        } else {
            val saved = try {
                withContext(Dispatchers.IO) { conversationStore.latestComparisonReview(workspace,thread) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { null }
            comparisonReceipt = saved?.let { review ->
                val replies = withContext(Dispatchers.Default) {
                    review.replies.map { reply ->
                        val displayed = reviewedComparisonReply(reply.label,reply.response)
                        displayed.copy(responseClipped = reply.clipped || displayed.responseClipped,testEvidence=reply.testEvidence)
                    }
                }
                ChatComparisonReceipt(workspace,thread,review.messageId,replies)
            }
        }
    }
    LaunchedEffect(activeWorkspaceId) {
        retainContextReceipt = try {
            withContext(Dispatchers.IO) { conversationStore.keepsContextReceipts(activeWorkspaceId) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { receiptRetentionError = true; false }
    }
    LaunchedEffect(activeWorkspaceId,currentThread?.id,messages.lastOrNull()?.id,retainContextReceipt) {
        if (!retainContextReceipt) return@LaunchedEffect
        val thread = currentThread?.id ?: return@LaunchedEffect
        val workspace = activeWorkspaceId
        val saved = try { withContext(Dispatchers.IO) { conversationStore.latestContextReceipt(workspace,thread) } }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { receiptRetentionError = true; null }
        if (saved != null) {
            val data = saved.receipt
            contextReceipt = ChatContextReceipt(workspace,thread,saved.messageId,
                ChatContextLayers(data.recent,data.decisions,data.architecture,data.archived),
                data.followUp,data.textFiles,data.mediaFiles,data.planOnly,data.references)
        }
    }
    LaunchedEffect(queuedVoice?.id,isSending,currentThread?.id,voiceConversation,voiceForeground) {
        val message = queuedVoice ?: return@LaunchedEffect
        if (isSending) return@LaunchedEffect
        queuedVoice = null
        if (shouldReadVoiceConversation(voiceConversation,voiceForeground,voiceConversationThread,currentThread?.id,voiceDictating) &&
            message.threadId == currentThread?.id && message.role == AiConversationRole.ASSISTANT && !message.inherited) {
            offlineVoice.read(cleaned(message.displayText()))
        }
    }
    val visibleComparison = comparisonReceipt?.takeIf { review ->
        review.workspaceId == activeWorkspaceId && review.threadId == currentThread?.id &&
            messages.any { it.id == review.replyId }
    }
    if (showComparisonReview && visibleComparison != null) {
        val eligible = !isSending && !opening && !planning && ChatTool.TERMINAL in enabledTools &&
            boundAccess?.privateProject == true && boundAccess?.privateCommand != null && gate.pending == null
        val pairAction: ((Int,Int,String,String)->Unit)? = if(!eligible) null else { leftIndex,rightIndex,base,test ->
            val target=visibleComparison
            startChatOperation {
                showComparisonReview=false
                isSending=true
                activityStatus="Review isolated comparison tests"
                try {
                    val host=requireNotNull(currentProjectUiAccess())
                    require(latestComparisonWorkspace==target.workspaceId && currentThread?.id==target.threadId &&
                        host.privateProject && host.privateCommand!=null) { "Open the original private project and comparison." }
                    val left=target.replies[leftIndex]; val right=target.replies[rightIndex]
                    require(!left.responseClipped && !right.responseClipped && left.patches.size==1 && right.patches.size==1)
                    val a=validateComparisonPatch(left.patches.single()); val b=validateComparisonPatch(right.patches.single())
                    val script=comparisonTestScript(base,a,b,test)
                    val reviewText="Local clean HEAD: $base\nTest command: $test\nThree fresh detached worktrees; 45 seconds per test. " +
                        "No direct patch apply to the source project. Patched code and tests can access the app environment and network, so run only trusted code.\n\n" +
                        left.label+"\n"+a.text+"\n\n"+right.label+"\n"+b.text
                    check(gate.review("Review paired local patch tests?",reviewText,"Run isolated tests"))
                    val current=requireNotNull(currentProjectUiAccess(host))
                    require(latestComparisonWorkspace==target.workspaceId && currentThread?.id==target.threadId &&
                        current.privateProject && current.directory==host.directory && current.privateCommand!=null) {
                        "The project or conversation changed; tests not run."
                    }
                    activityStatus="Testing proposals in fresh worktrees"
                    val output=requireNotNull(current.privateCommand).invoke(script)
                    check(output.startsWith("Exit 0\n")) { "Comparison tests stopped before verified completion; inspect the local repository and worktree cleanup." }
                    val result=requireNotNull(parseLocalComparisonTest(output,base)) { "Incomplete comparison test evidence; no outcome was saved." }
                    val at=System.currentTimeMillis();val commandDigest=contentId(test.toByteArray())
                    val leftEvidence=AiComparisonTestEvidence(base,a.digest,commandDigest,result.baselineExit,result.left,at)
                    val rightEvidence=AiComparisonTestEvidence(base,b.digest,commandDigest,result.baselineExit,result.right,at)
                    withContext(Dispatchers.IO) {
                        conversationStore.saveComparisonTestPair(target.workspaceId,target.threadId,target.replyId,leftIndex,leftEvidence,rightIndex,rightEvidence)
                    }
                    if(latestComparisonWorkspace==target.workspaceId && currentThread?.id==target.threadId && comparisonReceipt?.replyId==target.replyId) {
                        comparisonReceipt=target.copy(replies=target.replies.mapIndexed { index,reply -> when(index) {
                            leftIndex -> reply.copy(testEvidence=leftEvidence)
                            rightIndex -> reply.copy(testEvidence=rightEvidence)
                            else -> reply
                        } })
                        showComparisonReview=true
                        chatError="Recorded paired results. Open Test results."
                    }
                } catch(cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
                catch(error:Exception) { chatError=cleaned(error.message ?: "Comparison testing failed").take(300) }
                finally { isSending=false; activityStatus="" }
            }
        }
        ComparisonReviewDialog(visibleComparison.replies,testPair=pairAction) { showComparisonReview=false }
    }
    if(showChatActions){
        ChatActionsDialog(
            sections=listOf(
                ChatControlSection("Chat controls",buildList{
                    add(ChatControlAction("Choose a model",Icons.Filled.AutoAwesome){showChatActions=false;openModelsPicker()})
                    add(ChatControlAction("Review permissions",Icons.Filled.Tune){showChatActions=false;showPermissions=true})
                    add(ChatControlAction("Choose tools",Icons.Outlined.ViewInAr){showChatActions=false;showTools=true})
                    add(ChatControlAction("Inspect chat context",Icons.Outlined.Layers){showChatActions=false;showContextInspector=true})
                    if(visibleComparison!=null)add(ChatControlAction("Review model comparison",Icons.Outlined.Group){
                        showChatActions=false;showComparisonReview=true
                    })
                }),
                ChatControlSection("Project and workflow",buildList{
                    add(ChatControlAction("UI Designer",Icons.Outlined.GridView){showChatActions=false;showDesigner=true})
                    add(ChatControlAction("Project tasks",Icons.Filled.List){showChatActions=false;showWorkspaceTasks=true})
                    if(boundAccess?.excerptStorage!=null)add(ChatControlAction("Project excerpt",Icons.Filled.Code,
                        enabled=!isSending&&!opening,tag="chat-project-excerpt-actions"){
                        showChatActions=false
                        if(currentProjectUiAccess()?.excerptStorage!=null)showProjectExcerpt=true
                    })
                    add(ChatControlAction("Prompt recipes",Icons.Outlined.BookmarkBorder,enabled=!isSending&&!opening,
                        tag="chat-prompt-recipes-actions"){showChatActions=false;showPromptRecipes=true})
                    if(boundAccess?.pairedCheckpoints!=null)add(ChatControlAction("Chat and source checkpoint",Icons.Filled.History){
                        showChatActions=false
                        if(currentProjectUiAccess()?.pairedCheckpoints!=null)showPairedCheckpoints=true
                    })
                }),
                ChatControlSection("Memory and rules",listOf(
                    ChatControlAction("Project decisions",Icons.Filled.Description){showChatActions=false;showProjectDecisions=true},
                    ChatControlAction("Saved AI corrections",Icons.Filled.CheckCircle){showChatActions=false;showProjectCorrections=true},
                    ChatControlAction("Project AI rules",Icons.Filled.List){showChatActions=false;showAiRules=true},
                    ChatControlAction("Project architecture memory",Icons.Outlined.Layers){showChatActions=false;showArchitectureMemory=true},
                    ChatControlAction("Older chat memory",Icons.Filled.History){showChatActions=false;showOlderChatMemory=true},
                )),
                ChatControlSection("Voice",listOf(
                    ChatControlAction(if(voiceConversation)"End voice conversation"else"Start voice conversation",Icons.Filled.Mic,
                        enabled=!isSending&&!opening){
                        showChatActions=false
                        queuedVoice=null
                        voiceConversation=!voiceConversation
                        voiceConversationThread=currentThread?.id
                        if(!voiceConversation)offlineVoice.stop()
                    }
                ),note="Voice conversation uses your Android recognizer for an editable draft; the installed offline voice reads new completed replies aloud only while visible. Dictation provider may use internet; Send remains explicit.")
            ),
            close={showChatActions=false},
        )
    }

    if (showPairedCheckpoints) boundAccess?.pairedCheckpoints?.let { checkpoints ->
        fun checkpointScopeCurrent()=currentProjectUiAccess()?.pairedCheckpoints===checkpoints&&!isSending&&!opening
        PairedChatCheckpointDialog(checkpoints,conversationStore,currentThread,
            messages.lastOrNull()?.id, openBranch = { fork ->
                showPairedCheckpoints = false
                if(checkpointScopeCurrent()&&fork.workspaceId==activeWorkspaceId)scope.launch { openThread(fork) }
            },scopeCurrent=::checkpointScopeCurrent,close = { showPairedCheckpoints = false })
    }

    if (showOlderChatMemory) OlderChatMemoryDialog(conversationStore,activeWorkspaceId,currentThread?.id) {
        showOlderChatMemory = false
    }

    if (showArchitectureMemory) ProjectArchitectureDialog(architectureMemory,ui.shareArchitectureMemory,
        change = { share -> settings.save(settings.options.copy(shareArchitectureMemory = share)) },
        close = { showArchitectureMemory = false })

    if (showAiRules) ProjectAiRulesDialog(aiRuleMemory) { showAiRules=false }
    if (showProjectCorrections) ProjectCorrectionDialog(correctionMemory,includeCorrections,onInclude={ value ->
        includeCorrections=value
        preferences.edit().putBoolean(correctionShareKey(activeWorkspaceId),value).apply()
    },close={showProjectCorrections=false})
    if (showProjectDecisions) ProjectDecisionDialog(decisionMemory, includeDecisions, onInclude = {
        includeDecisions = it
        preferences.edit().putBoolean(decisionKey, it).apply()
    }, close = { showProjectDecisions = false })

    if (showWorkspaceTasks) WorkspaceTaskDialog(
        workspaceId = activeWorkspaceId,
        store = conversationStore,
        revision = taskRevision,
        initialTask=newlySavedTask,
        onDismiss = { showWorkspaceTasks = false;newlySavedTask=null },
        onDraft = { task ->
            if (!isSending && !opening) {
                updateDraft(if (draft.isBlank()) task else "$draft\n\n$task")
                showWorkspaceTasks = false
                newlySavedTask=null
            }
        },
    )

    pendingFollowUp?.let { selected ->
        val valid = selected.threadId==currentThread?.id && messages.any{it.id==selected.id}
        if(valid)ChatFollowUpDialog(messages.lastOrNull()?.id==selected.id,{pendingFollowUp=null}){action->
            val latest=messages.lastOrNull()?.id==selected.id
            val existing=draft
            val sourceThread=currentThread?.id
            val sourceWorkspace=activeWorkspaceId
            val sourceGeneration=threadGeneration
            pendingFollowUp=null
            scope.launch {
                val next=withContext(Dispatchers.Default){buildChatFollowUp(existing,selected.displayText(),latest,action)}
                // A slow redaction of an older answer must never replace newly typed text or another conversation.
                val sameScope=latestComparisonWorkspace==sourceWorkspace&&currentThread?.id==sourceThread&&
                    threadGeneration==sourceGeneration&&messages.any{it.id==selected.id}
                if(next!=null&&!isSending&&!opening&&sameScope&&draft==existing){
                    updateDraft(next);chatError="Follow-up drafted. Review and send when ready."
                }else if(sameScope){
                    chatError="Could not add the follow-up without changing your existing draft. Review the draft and retry."
                }
            }
        }
    }

    if (showContextInspector) {
        val receipt = contextReceipt?.takeIf { saved ->
            saved.workspaceId == activeWorkspaceId && saved.threadId == currentThread?.id && messages.any { it.id == saved.replyId }
        }
        AlertDialog(
            onDismissRequest = { showContextInspector = false },
            title = { Text("Chat context") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChatDraftScopeDetails(draftScope,draft.length,files.size,enabledTools.size,isSending)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Keep last context receipt", style = MaterialTheme.typography.titleSmall)
                            Text("Optional. Saves the latest redacted, bounded historical receipt per chat in this workspace, even if memory settings change. Turning off deletes all saved receipts.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = retainContextReceipt, enabled = !receiptRetentionBusy, onCheckedChange = { enabled ->
                            receiptRetentionBusy = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { conversationStore.setContextReceipts(activeWorkspaceId,enabled) }
                                    retainContextReceipt = enabled
                                    receiptRetentionError = false
                                    if (!enabled) contextReceipt = null
                                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                catch (_: Exception) { receiptRetentionError = true }
                                finally { receiptRetentionBusy = false }
                            }
                        }, modifier = Modifier.testTag("keep-context-receipt"))
                    }
                    if (receiptRetentionError) Note("Saved context receipt settings could not be updated or loaded.")
                    if (receipt == null) Text("Send a message in this chat to inspect its context.")
                    else {
                        Text("Context AstraCode prepared for the latest completed turn. Provider formatting can differ. The current request, attachment contents, tool results and skill instructions are not shown.")
                        ChatSelectedContextSize(receipt.initial,receipt.followUp)
                        messages.firstOrNull{it.id==receipt.replyId}?.let{recorded->
                            Note("Reported usage · Input "+(recorded.inputTokens?.toString()?:"not reported")+" · Output "+(recorded.outputTokens?.toString()?:"not reported")+" tokens")
                            if(recorded.inputTokens==null&&recorded.estimatedInputTokens!=null)
                                Note("Local input estimate ~"+recorded.estimatedInputTokens+" tokens; not provider billing.")
                            if(!isSending&&messages.lastOrNull()?.id==receipt.replyId)usage?.estimatedCostUsd?.takeIf{it.isFinite()&&it>=0}?.let{cost->
                                Note("Latest received cost estimate · USD "+String.format(Locale.US,"%.5f",cost)+"; not an invoice or spending guarantee.")
                            }
                        }
                        if (receipt.textFiles > 0) Text("Text file references: ${receipt.textFiles}")
                        if (receipt.mediaFiles > 0) Text("Media attachments prepared: ${receipt.mediaFiles}")
                        if (receipt.planOnly) Text("Plan-only request instructions included.")
                        if (receipt.references.isNotEmpty()) {
                            Text("Prepared attachment and selected-skill references · context budget notes",style=MaterialTheme.typography.titleSmall)
                            receipt.references.forEach { Note(it) }
                        }
                        Note("Recorded Actions show subsequent tool operations. Exact provider formatting and raw reference or tool contents are intentionally not retained here.")
                        val layers = receipt.initial.visibleLayers()
                        if (layers.isEmpty()) Text("No saved chat or project memory included.")
                        layers.forEach { (name, body) ->
                            Text(name, style = MaterialTheme.typography.titleSmall)
                            SelectionContainer { Text(body) }
                        }
                        receipt.followUp?.let { history ->
                            Text("Tool follow-up chat excerpts", style = MaterialTheme.typography.titleSmall)
                            Text(history.ifBlank { "No earlier chat excerpts." })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showContextInspector = false }) { Text("Close") } },
        )
    }

    if (showPermissions) PermissionDialog(permissions, { showPermissions = false }) { selected ->
        permissions = selected
        selected.save(preferences, activeWorkspaceId)
        if (selected.level != AccessLevel.MODERATE) {
            enabledTools = enabledTools + options.filter { selected.automatic(it.grant) }
            preferences.edit().putBoolean("$toolKey-v2",true).putStringSet(toolKey, enabledTools.map { it.name }.toSet()).apply()
        }
        showPermissions = false
    }
    commandReport?.takeIf{it.matches(activeWorkspaceId,currentThread?.id,messages,boundAccess)}?.let { receipt ->
        fun sameScope()=receipt.matches(latestComparisonWorkspace,currentThread?.id,messages,currentProjectUiAccess())&&!isSending&&!opening
        ChatCommandResultDialog(receipt.output,sameScope(),{commandReport=null},
            openDiagnostic=boundAccess?.takeIf{it.privateProject}?.jump?.takeUnless{isSending||opening}?.let{{path,line->
                commandReport=null
                if(sameScope())currentProjectUiAccess()?.takeIf{it.privateProject}?.jump?.invoke(path,line)
            }}){
            if(!sameScope()){commandReport=null;return@ChatCommandResultDialog}
            val next=buildCommandInvestigationDraft(draft,receipt.output)
            if(next!=null){updateDraft(next);commandReport=null;chatError="Investigation drafted. Review before sending."}
            else {commandReport=null;chatError="Shorten your existing draft before adding the investigation."}
        }
    }
    lookup?.let { activity ->
        ChatLookup(messages, activity, chatError ?: activityStatus, { lookup = null }) { index ->
            lookup = null
            if(index in messages.indices){followReplies=false;listState.requestScrollToItem(index)}
        }
    }
    if (showTools) ToolSettings(options, enabledTools, { selected ->
        enabledTools = selected
        permissions.save(preferences, activeWorkspaceId)
        preferences.edit().putBoolean("$toolKey-v2",true).putStringSet(toolKey, selected.map { it.name }.toSet()).apply()
        showTools = false
    }, { showTools = false })
    if (showModelSheet || showKeyDialog || showProviders) {
        ChatModels(route, preferences, assistant, showKeyDialog,
            onSelect = ::selectRoute,
            onDismiss = { showKeyDialog = false; showModelSheet = false; showProviders = false }, startProviders = showProviders, workspaceId=activeWorkspaceId)
    }
    if (showSkills && boundShelf != null) {
        val before = remember(boundShelf) { boundShelf.skills.map { it.id }.toSet() }
        ProjectSkillPicker(boundShelf,scopeCurrent={currentProjectShelf(boundShelf)}) {
            if(currentProjectShelf(boundShelf)){
                val selected=boundShelf.skills.map{it.id}.toSet()
                explicitlyPickedSkillIds=(explicitlyPickedSkillIds+(selected-before)).intersect(selected)
            }
            showSkills=false
        }
    }
    if (showTeam && !savingRoom && !deletingThread) {
        ChatTeamPicker(preferences, route, workers,
            assistant=assistant,
            manage = onManageAgents?.takeIf{boundAccess!=null}?.let { open ->
                { showTeam=false
                    if(currentProjectUiAccess()!=null)open()
                }
            },
            requestSynthesis = offerSynthesis, rememberRoom = rememberRoomTeam,
            onSelect = { selected, review, remember ->
                if(!savingRoom&&!deletingThread&&!isSending&&!opening&&latestComparisonWorkspace==activeWorkspaceId){
                    workers = selected; offerSynthesis = review; rememberRoomTeam = remember; roomNeedsReview = false
                    showTeam = false; chatError = null
                    currentThread?.id?.let { id ->
                        persistRoomSelection(id,selected.takeIf{remember},review)
                    }
                }
            },
            onDismiss = { showTeam = false })
    }
    deleting?.let { target ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete from here?") },
            text = { Text("This removes this message and all later turns in the conversation.") },
            confirmButton = { TextButton({
                val thread = currentThread ?: return@TextButton
                deleting = null
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) { conversationStore.removeMessagesFrom(thread.id, target.id) }
                        if (currentThread?.id == thread.id) openThread(thread)
                        refreshHistory()
                    }.onFailure { chatError = it.message ?: "Could not delete messages" }
                }
            }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })
    }

    if (showRenameDialog && renameTarget != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Rename conversation", color = MaterialTheme.colorScheme.onSurface) },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it.take(80) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = darkChatFieldColors(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = renameTarget ?: return@TextButton
                    scope.launch {
                        runCatching {
                            check(latestComparisonWorkspace==activeWorkspaceId&&target.workspaceId==activeWorkspaceId){
                                "Open the original project before renaming this conversation."
                            }
                            withContext(Dispatchers.IO) { conversationStore.renameThread(target.id, renameValue) }
                        }
                            .onSuccess {
                                if (currentThread?.id == target.id) currentThread = withContext(Dispatchers.IO) { conversationStore.getThread(target.id) }
                                refreshHistory("")
                                showRenameDialog = false
                            }.onFailure { chatError = it.message ?: "Conversation could not be renamed." }
                    }
                }, enabled = renameValue.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") } },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if(!deletingThread)deleteTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Delete conversation?", color = MaterialTheme.colorScheme.onSurface) },
            text = { Text("This permanently deletes the conversation and its stored messages.", color = MaterialTheme.colorScheme.onSurfaceVariant) },
            confirmButton = {
                TextButton(onClick = {
                    // A stale confirmation must not change even paired-checkpoint
                    // metadata while another room mutation or reply is active.
                    if(!savingRoom&&!deletingThread&&!isSending&&!opening){
                        deletingThread=true
                        scope.launch(Dispatchers.Main.immediate) {
                            var pending:RoomTeamSelection?=null
                            val result=try {
                                check(!savingRoom&&latestComparisonWorkspace==activeWorkspaceId&&target.workspaceId==activeWorkspaceId){
                                    "Open the original project and wait for the room configuration before deleting."
                                }
                                val selection=roomTeams.reserveDeletion(target.id)
                                pending=selection
                                currentProjectUiAccess()?.pairedCheckpoints?.forgetForThread(target.id)
                                roomTeams.beginDeletion(preferences,selection)
                                withContext(Dispatchers.IO) {
                                    check(roomTeams.finishSelection(preferences,selection,null)){"Room selection changed before deletion."}
                                    conversationStore.deleteThread(target.id)
                                }
                                preferences.edit().remove(roomTeamEnabledKey(target.id)).apply()
                                Result.success(Unit)
                            }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                            catch(error:Exception){Result.failure(error)}
                            finally{
                                pending?.let{roomTeams.abandonSelection(preferences,it)}
                                deletingThread=false
                            }
                            result.onSuccess {
                                drafts.remove(target.id)
                                if (currentThread?.id == target.id) createNewConversation()
                                refreshHistory("")
                                preferences.edit().remove("chat_route_" + target.id).remove("chat_model_" + target.id).apply()
                                deleteTarget = null
                            }.onFailure { chatError = it.message ?: "Conversation could not be deleted." }
                        }
                    }
                },enabled=!savingRoom&&!deletingThread&&!isSending&&!opening) { Text("Delete", color = MaterialTheme.colorScheme.onSurface) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null },enabled=!deletingThread) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HistoryDrawer(
    threads: List<AiOrganizedThread>,
    currentThreadId: String?,
    search: String,
    loading: Boolean,
    filter:AiConversationFilter,
    mutating:Boolean,
    notice:String,
    onFilter:(AiConversationFilter)->Unit,
    onPin:(AiOrganizedThread)->Unit,
    onArchive:(AiOrganizedThread)->Unit,
    onDraftInbox:()->Unit,
    onReviewInbox:()->Unit,
    onSearch: (String) -> Unit,
    onNew: () -> Unit,
    onClose: () -> Unit,
    onOpen: (AiConversationThread) -> Unit,
    onRename: (AiConversationThread) -> Unit,
    onDelete: (AiConversationThread) -> Unit,
    onExport: ((AiConversationThread) -> Unit)?,
    draftRecovery: Boolean,
    recoveryError: Boolean,
    onDraftRecovery: (Boolean) -> Unit,
) {
    val colors=MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxSize().background(colors.surface).statusBarsPadding().navigationBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min=60.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = colors.surfaceContainerHigh) {
                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.ChatBubbleOutline, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.width(8.dp))
            Text("Conversations", color = colors.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Button(
                onClick = onNew,
                colors = ButtonDefaults.buttonColors(containerColor = colors.onSurface, contentColor = colors.background),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                modifier=Modifier.heightIn(min=48.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("New", fontSize = 12.sp)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Close history", tint = colors.onSurfaceVariant)
            }
        }
        Divider(color = colors.outlineVariant)
        OutlinedTextField(
            value = search,
            onValueChange = onSearch,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("chat-history-search"),
            singleLine = true,
            placeholder = { Text("Search chats & code…", color = colors.onSurfaceVariant) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant) },
            colors = darkChatFieldColors(),
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=10.dp),
            horizontalArrangement=Arrangement.spacedBy(6.dp)){
            AiConversationFilter.entries.forEach{choice->
                val title=when(choice){
                    AiConversationFilter.ACTIVE->"Active";AiConversationFilter.PINNED->"Pinned"
                    AiConversationFilter.ARCHIVED->"Archived";AiConversationFilter.ALL->"All"
                }
                FilterChip(filter==choice,{onFilter(choice)},{Text(title)},enabled=!mutating,
                    modifier=Modifier.heightIn(min=48.dp).testTag("chat-history-filter-"+choice.name.lowercase(Locale.ROOT)))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton(onDraftInbox,Modifier.weight(1f).heightIn(min=48.dp).testTag("chat-history-drafts"),
                contentPadding=androidx.compose.foundation.layout.PaddingValues(horizontal=7.dp,vertical=7.dp),enabled=!mutating){
                Icon(Icons.Outlined.EditNote,null,Modifier.size(18.dp));Spacer(Modifier.width(4.dp));Text("Drafts")
            }
            OutlinedButton(onReviewInbox,Modifier.weight(1f).heightIn(min=48.dp).testTag("chat-history-review"),
                contentPadding=androidx.compose.foundation.layout.PaddingValues(horizontal=7.dp,vertical=7.dp),enabled=!mutating){
                Icon(Icons.Outlined.AssignmentLate,null,Modifier.size(18.dp));Spacer(Modifier.width(4.dp));Text("Review")
            }
        }
        if(notice.isNotBlank())Text(notice,Modifier.padding(horizontal=13.dp,vertical=3.dp),
            style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        if (loading||mutating) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal=12.dp).testTag("chat-history-loading"))
        }
        if (!loading && threads.isEmpty()) {
            Text(if(filter==AiConversationFilter.ACTIVE&&search.isBlank())"No conversations yet."else"No matching conversations.",
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(18.dp))
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            val grouped = threads.groupBy { item ->
                if(item.pinned&&!item.archived)"Pinned"else historyGroup(item.thread.updatedAtEpochMillis)
            }
            val order = listOf("Pinned","Today", "Yesterday", "Previous 7 Days", "Earlier")
            order.forEach { group ->
                val values = grouped[group].orEmpty()
                if (values.isNotEmpty()) {
                    item(key = "group-" + group) {
                        Text(group.uppercase(Locale.getDefault()), color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,fontWeight=FontWeight.SemiBold,letterSpacing=1.sp,
                            modifier=Modifier.padding(start=10.dp,top=8.dp,bottom=4.dp))
                    }
                    items(values,key={it.thread.id}) { item ->
                        val thread=item.thread
                        var menuExpanded by remember(thread.id) { mutableStateOf(false) }
                        Row(
                            modifier = Modifier.fillMaxWidth().glass(active=thread.id==currentThreadId,radius=14)
                                .combinedClickable(enabled=!mutating&&!loading,onClick = { onOpen(thread) }, onLongClick = { menuExpanded = true })
                                .heightIn(min=56.dp).testTag("chat-history-thread-"+thread.id)
                                .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(when{item.archived->Icons.Outlined.Archive;item.pinned->Icons.Outlined.PushPin;else->Icons.Outlined.ChatBubbleOutline},
                                null,tint=if(thread.id==currentThreadId||item.pinned)colors.secondary else colors.onSurfaceVariant,modifier=Modifier.size(22.dp))
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                                Text(thread.title, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                                val prefix=buildList{if(thread.id==currentThreadId)add("Open");if(item.pinned)add("Pinned");if(item.archived)add("Archived")}
                                    .joinToString(" · ").let{if(it.isEmpty())""else"$it · "}
                                Text(prefix+thread.messageCount.toString()+" messages · "+formatTime(thread.updatedAtEpochMillis),
                                    color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                            Box {
                                IconButton(onClick={menuExpanded=true},modifier=Modifier.size(48.dp).testTag("chat-history-options-"+thread.id),enabled=!mutating&&!loading){
                                    Icon(Icons.Filled.MoreVert,contentDescription="Conversation options",tint=colors.onSurfaceVariant,modifier=Modifier.size(20.dp))
                                }
                                DropdownMenu(expanded=menuExpanded,onDismissRequest={menuExpanded=false}){
                                    DropdownMenuItem(text={Text(if(item.pinned)"Unpin conversation"else"Pin conversation")},
                                        leadingIcon={Icon(Icons.Outlined.PushPin,null)},enabled=!mutating&&!loading,
                                        modifier=Modifier.testTag("chat-history-pin-"+thread.id),
                                        onClick={menuExpanded=false;onPin(item)})
                                    DropdownMenuItem(text={Text(if(item.archived)"Restore conversation"else"Archive conversation")},
                                        leadingIcon={Icon(Icons.Outlined.Archive,null)},enabled=!mutating&&!loading,
                                        modifier=Modifier.testTag("chat-history-archive-"+thread.id),
                                        onClick={menuExpanded=false;onArchive(item)})
                                    if(onExport!=null)DropdownMenuItem(text={Text("Export")},enabled=!mutating&&!loading,onClick={menuExpanded=false;onExport(thread)})
                                    DropdownMenuItem(text={Text("Rename")},enabled=!mutating&&!loading,onClick={menuExpanded=false;onRename(thread)})
                                    DropdownMenuItem(text={Text("Delete")},enabled=!mutating&&!loading,onClick={menuExpanded=false;onDelete(thread)})
                                }
                            }
                        }
                    }
                }
            }
        }
        Divider(color = colors.outlineVariant)
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Recover drafts", style = MaterialTheme.typography.labelLarge)
                    if (recoveryError) Note("Couldn’t update saved drafts")
                    else if (draftRecovery) Note("Encrypted for 7 days · Turn off to clear")
                }
                androidx.compose.material3.Switch(draftRecovery,onDraftRecovery,modifier=Modifier.testTag("chat-draft-recovery"))
            }
        }
    }
}

/** Activity results never follow a later conversation or workspace selection. */
internal data class ChatVoiceTarget(val workspace: String,val thread: String?,val generation: Int) {
    fun matches(activeWorkspace: String,activeThread: String?,activeGeneration: Int,ready: Boolean): Boolean =
        ready && workspace == activeWorkspace && thread == activeThread && generation == activeGeneration
}

internal fun mergeVoiceDraft(existing: String,spoken: String): String? {
    if (existing.length > 30_000 || spoken.length > 30_000) return null
    val combined = (existing.trimEnd() + " " + spoken).trimStart()
    return combined.takeIf { it.length <= 30_000 }
}

private fun AiConversationMessage.displayText() =
    if (role == AiConversationRole.ASSISTANT) ChatProtocol.visible(content,streaming = false) else content

private data class ScopedChatCommandReceipt(val workspaceId:String,val threadId:String,val messageId:Long,
    val accessWorkspaceId:String?,val directory:String,val output:String){
    fun matches(workspace:String,thread:String?,messages:List<AiConversationMessage>,access:ChatAccess?)=
        workspace==workspaceId&&thread==threadId&&access!=null&&access.workspaceId==accessWorkspaceId&&access.directory==directory&&
            messages.any{it.id==messageId&&it.threadId==threadId}
}

private data class ChatComparisonReceipt(
    val workspaceId: String,
    val threadId: String,
    val replyId: Long,
    val replies: List<ComparedReply>,
)

/** Prepared local send snapshot; data only, never stores API credentials. */
private data class PreparedChatTurn(
    val thread:AiConversationThread,
    val cache:ThreadMemory,
    val contextLayers:ChatContextLayers,
    val continuation:String,
    val contextReferences:List<String>,
    val providerCacheEnabled:Boolean,
    val question:String,
    val requiredQuestion:String,
    val historyContext:String,
)

private data class ChatContextReceipt(
    val workspaceId: String,
    val threadId: String,
    val replyId: Long,
    val initial: ChatContextLayers,
    val followUp: String?,
    val textFiles: Int,
    val mediaFiles: Int,
    val planOnly: Boolean,
    val references: List<String> = emptyList(),
)

/** Render the same enclosing assistant card during SSE and after persistence. */
@Composable
private fun AssistantReplyCard(content:@Composable androidx.compose.foundation.layout.ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=5.dp).chatPane(18)
        .testTag("assistant-reply-card").padding(12.dp),
        verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.AssistantReplyIdentity(label:String){
    Box(Modifier.size(34.dp).chatPane(10,true),contentAlignment=Alignment.Center){
        AstraMark(Modifier.size(21.dp))
    }
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(1.dp)){
        Text("Assistant",color=MaterialTheme.colorScheme.onSurface,
            style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold)
        Text(label,color=MaterialTheme.colorScheme.onSurfaceVariant,
            style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

/** An optimistic user echo only while the validated turn is being prepared locally. */
@Composable
private fun PendingChatUserBubble(text:String){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.Top){
        Box(Modifier.weight(1f,false).padding(start=46.dp,end=6.dp)){
            Text(text,color=MaterialTheme.colorScheme.onPrimaryContainer,style=MaterialTheme.typography.bodyLarge,
                modifier=Modifier.chatPane(20,true).padding(horizontal=12.dp,vertical=8.dp)
                    .testTag("chat-pending-user-message"))
        }
    }
}

/** Active reply has one card and one status row, in the actual scrolling transcript.
 * The same real tool records used by completed messages are available here, collapsed
 * until expanded. Partial tool calls never get invented result rows.
 */
@Composable
private fun LiveAssistantReplyCard(
    modelLabel:String,typing:ReplyTyping,streamStarted:Boolean,protocolDraft:Boolean,codeDraft:Boolean,
    status:String,waitingForPermission:Boolean,allowMotion:Boolean,actions:List<MessageActivity>,
    eventLabels:List<String>,usage:AiTokenUsage?,agentProgress:List<ComparisonAgentProgress>,
    reasoningPreview:List<AiStreamEvent.PublicReasoning>,
){
    val preparation=status.isBlank()||status in setOf("Preparing request…","Preparing response…","Thinking…")
    // Non-text provider or tool events have priority until actual new text resumes.
    val label=when{
        waitingForPermission->"Waiting for permission"
        !preparation&&status!="Replying…"->status
        streamStarted&&codeDraft->"Drafting code…"
        streamStarted&&protocolDraft->"Preparing tool call…"
        streamStarted->"Replying…"
        else->"Preparing response"
    }
    val terminal=label in setOf("Request failed","Request cancelled","Stopped","Response complete")||
        label.startsWith("Reply detached.")
    AssistantReplyCard{
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            AssistantReplyIdentity(modelLabel)
        }
        InlineReplyStatus(label,running=!waitingForPermission&&!terminal,allowMotion=allowMotion,
            visualOnly=preparation&&!streamStarted&&!waitingForPermission)
        ChatThinkingDisclosure(actions,reasoningPreview)
        val records=remember(actions){actions.filterNot{it.kind==ActivityKind.SUMMARY}}
        ChatTrace(records,live=true)
        if(streamStarted)TypedBody(typing)
        ChatTrace(records,files=true)
        if(agentProgress.isNotEmpty())Column(verticalArrangement=Arrangement.spacedBy(3.dp)){
            agentProgress.forEach{progress->Text(progress.wireLine(),style=MaterialTheme.typography.labelSmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
        // Avoid repeating the same tool labels in a separate strip. Retain actual
        // usage and any pending transport events until a recorded action exists.
        val labels=if(records.isEmpty()&&agentProgress.isEmpty())eventLabels else emptyList()
        if(labels.isNotEmpty()||usage!=null)ActivityTray("",labels,usage)
    }
}

/** The animation reads its phase in draw, not in the chat layout's recomposition.
 * With reduced motion the same operation is represented by a stable readable label.
 */
@Composable
private fun InlineReplyStatus(label:String,running:Boolean,allowMotion:Boolean,visualOnly:Boolean=false){
    Row(Modifier.fillMaxWidth().chatPane(9).testTag("streaming-status").padding(horizontal=8.dp,vertical=4.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
        if(running&&allowMotion) ReplyActivityDots(label)
        else Icon(Icons.Outlined.Info,null,Modifier.size(15.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
        if(!visualOnly||!allowMotion||!running)Text(label,modifier=Modifier.weight(1f),
            style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReplyActivityDots(label:String){
    val phase=rememberInfiniteTransition(label="reply-activity").animateFloat(
        initialValue=0f,targetValue=1f,
        animationSpec=infiniteRepeatable(tween(900,easing=LinearEasing)),label="reply-dot-phase")
    val color=MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(width=30.dp,height=18.dp).semantics{contentDescription=label}
        .testTag("chat-inline-activity-animation")){
        val progress=phase.value
        for(index in 0..2){
            val wave=((kotlin.math.cos((progress-index/3f)*2.0*Math.PI)+1.0)/2.0).toFloat()
            drawCircle(color=color.copy(alpha=0.3f+0.7f*wave),radius=2.6.dp.toPx(),
                center=Offset(size.width/2f+(index-1)*9.dp.toPx(),size.height/2f))
        }
    }
}

@Composable
private fun ChatMessageItem(
    latest: Boolean,
    finishing:Boolean,
    message: AiConversationMessage,
    openFile: ((String) -> Unit)?,
    typing: ReplyTyping?,
    providerName: String,
    showTokens: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onReadOffline: () -> Unit,
    onAnswerQuestion:((String)->Boolean)?,
    onFollowUp:(()->Unit)?,
    onInspectContext:(()->Unit)?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onBranch: () -> Unit,
    onSaveTask: () -> Unit,
    review: ((String) -> Unit)?,
) {
    var menuExpanded by remember(message.id) { mutableStateOf(false) }
    val isUser = message.role == AiConversationRole.USER
    if (isUser) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Top) {
            Box(Modifier.weight(1f, false).padding(start = 46.dp, end = 6.dp)) {
                Text(message.content, color = MaterialTheme.colorScheme.onPrimaryContainer, style=MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.chatPane(20, true).combinedClickable(onClick = {}, onLongClick = { menuExpanded = true })
                        .padding(horizontal = 12.dp, vertical = 8.dp))
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) }, onClick = { menuExpanded = false; onEdit() })
                    DropdownMenuItem(text = { Text("Copy") }, leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) }, onClick = { menuExpanded = false; onCopy() })
                    DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) }, onClick = { menuExpanded = false; onShare() })
                    DropdownMenuItem(text = { Text("Branch from here") }, onClick = { menuExpanded = false; onBranch() })
                    DropdownMenuItem(text = { Text("Save as project task") }, onClick = { menuExpanded = false; onSaveTask() })
                    DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) }, onClick = { menuExpanded = false; onDelete() })
                }
            }

        }
    } else {
        val question=remember(message.content){ChatQuestionProtocol.parse(message.content)}
        AssistantReplyCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistantReplyIdentity(providerName + " · " + message.modelId.orEmpty())
                message.durationMillis?.let {
                    if(message.content==INTERRUPTED_USAGE_NOTICE)Text("Interrupted",color=MaterialTheme.colorScheme.error,fontSize=11.sp)
                    else if(question!=null)Text("Question",color=MaterialTheme.colorScheme.primary,fontSize=11.sp)
                    else if (!ChatProtocol.hasRequest(message.content) && message.activity.none { action -> !action.succeeded })
                        Icon(Icons.Filled.Check, "Response received", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
                    else Text("Review", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                    Text(String.format(Locale.getDefault(), "%.1fs",it / 1000.0),fontSize = 11.sp)
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Message options", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text("Copy message") }, leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) }, onClick = { menuExpanded = false; onCopy() })
                        DropdownMenuItem(text = { Text("Read aloud offline") }, onClick = { menuExpanded = false; onReadOffline() })
                        DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) }, onClick = { menuExpanded = false; onShare() })
                    DropdownMenuItem(text = { Text("Branch from here") }, onClick = { menuExpanded = false; onBranch() })
                    DropdownMenuItem(text = { Text("Save as project task") }, onClick = { menuExpanded = false; onSaveTask() })
                    }
                }
            }
            ChatThinkingDisclosure(message.activity)
            ChatTrace(message.activity, openFile = openFile)
            if(question!=null)ChatUserQuestionCard(question,onAnswerQuestion)
            else if (typing != null) TypedBody(typing,review)
            else MessageBody(remember(message.content) { message.displayText() },review)
            ChatTrace(message.activity, files = true, openFile = openFile)
            if(finishing) InlineReplyStatus("Updating conversation…",running=false,allowMotion=false)
            val input = message.inputTokens?.toString() ?: message.estimatedInputTokens?.let { "~$it" } ?: "—"
            val output = message.outputTokens?.toString() ?: "—"
            if(message.inherited) Text("From parent conversation",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
            else if(showTokens){
                Text("Input $input  ·  Output $output tokens",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
                if(message.inputTokens==null||message.outputTokens==null)Note("~ means a local input estimate; — means not reported. Output is not guessed.")
            }
            if(onFollowUp!=null||onInspectContext!=null)Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically){
                if(onFollowUp!=null)TextButton(onFollowUp,Modifier.heightIn(min=48.dp).testTag("chat-followup-"+message.id)){
                    Icon(Icons.Outlined.Forum,null,Modifier.size(17.dp));Spacer(Modifier.width(5.dp));Text("Follow up")
                }
                if(onInspectContext!=null)TextButton(onInspectContext,Modifier.heightIn(min=48.dp).testTag("chat-message-context-"+message.id)){
                    Icon(Icons.Outlined.Layers,null,Modifier.size(17.dp));Spacer(Modifier.width(5.dp));Text("Context receipt")
                }
            }
        }
    }
}

@Composable
private fun ActivityTray(status: String, events: List<String>, usage: AiTokenUsage?) {
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (status.isNotBlank()) ActivityPill(status, Icons.Filled.Psychology)
        events.takeLast(5).forEach { ActivityPill(it, Icons.Filled.CheckCircle) }
        usage?.let { ActivityPill("Input " + (it.inputTokens ?: "—") + " · Output " + (it.outputTokens ?: "—") + " tokens", Icons.Filled.Check) }
        usage?.estimatedCostUsd?.let { ActivityPill("Estimated "+String.format(Locale.US, "$%.5f", it), Icons.Filled.Tune) }
    }
}

@Composable
private fun ActivityPill(text: String, icon: ImageVector) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = CircleShape) {
        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(13.dp))
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}


private data class ChatControlAction(
    val label:String,val icon:ImageVector,val enabled:Boolean=true,val tag:String="",val click:()->Unit,
)
private data class ChatControlSection(val label:String,val actions:List<ChatControlAction>,val note:String?=null)

@Composable
private fun ChatActionsDialog(sections:List<ChatControlSection>,close:()->Unit){
    AlertDialog(onDismissRequest=close,title={Text("AI actions")},
        containerColor=MaterialTheme.colorScheme.surfaceContainerLow,
        text={
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("chat-controls-list"),
                verticalArrangement=Arrangement.spacedBy(12.dp)){
                sections.forEach{section->
                    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Text(section.label,style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,
                            color=MaterialTheme.colorScheme.secondary)
                        section.actions.forEach{action->
                            val scheme=MaterialTheme.colorScheme
                            val ink=if(action.enabled)scheme.onSurface else scheme.onSurfaceVariant
                            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).chatPane(10)
                                .then(if(action.tag.isBlank())Modifier else Modifier.testTag(action.tag))
                                .clickable(enabled=action.enabled,role=androidx.compose.ui.semantics.Role.Button,onClick=action.click)
                                .padding(horizontal=10.dp,vertical=6.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                Icon(action.icon,null,Modifier.size(19.dp),tint=if(action.enabled)scheme.secondary else scheme.onSurfaceVariant)
                                Text(action.label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,color=ink)
                                Icon(Icons.Filled.ChevronRight,null,Modifier.size(16.dp),tint=scheme.onSurfaceVariant)
                            }
                        }
                        section.note?.let{Note(it)}
                    }
                }
            }
        },confirmButton={TextButton(close,Modifier.heightIn(min=48.dp)){Text("Close")}})
}

@Composable
private fun QuickChip(
    label: String,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(onClick = onClick, modifier = modifier, color = MaterialTheme.colorScheme.surfaceContainerLow, shape = CircleShape) {
        Row(modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(14.dp))
            Text(label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun ChatComposer(
    onMission: (() -> Unit)?,
    planning: Boolean,
    togglePlan: () -> Unit,
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onAttach: () -> Unit,
    hasFiles: Boolean,
    onActions: () -> Unit,
    permissionLabel: String,
    onPermissions: () -> Unit,
    scopeLabel:String,
    onContextScope:()->Unit,
    onFindMessages:()->Unit,
    onPromptRecipes:()->Unit,
    toolsEnabled: Boolean,
    onVoice: () -> Unit,
    onTerminal: (() -> Unit)?,
    onAgents: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    sending: Boolean,
    thinkingAvailability:ChatThinkingAvailability?=null,
    thinkingSelected:Boolean=false,
    toggleThinking:()->Unit={},
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).chatPane(22).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()){
            val compactInput=maxWidth<260.dp||(LocalDensity.current.fontScale>=1.8f&&maxWidth<320.dp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                IconButton(onAttach,Modifier.size(48.dp).chatPane(12),enabled = enabled) {
                    Icon(Icons.Filled.Add, "Attach text or dictate",Modifier.size(22.dp))
                }
                Row(Modifier.weight(1f).background(MaterialTheme.colorScheme.surfaceContainer,MaterialTheme.shapes.medium)
                    .padding(start=8.dp),verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if(value.isNotBlank()||hasFiles)Text(scopeLabel,style=MaterialTheme.typography.labelSmall,
                            color=MaterialTheme.colorScheme.secondary,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.testTag("chat-scope-indicator"))
                        Box(Modifier.fillMaxWidth().heightIn(min = 42.dp,max = 114.dp),contentAlignment = Alignment.CenterStart) {
                            if (value.isEmpty()) Text(if (planning) "What should we plan?" else "Ask AstraCode anything…",color = MaterialTheme.colorScheme.onSurfaceVariant,fontSize = 14.sp,maxLines = 2,overflow = TextOverflow.Ellipsis)
                            BasicTextField(value,onValueChange,enabled = enabled,modifier = Modifier.fillMaxWidth().testTag("ai-chat-composer"),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),maxLines = 4)
                        }
                    }
                    // On an exceptionally narrow keyboard layout, retain the full text field.
                    // Dictation is still available through the attachment tray.
                    if(!compactInput)IconButton(onVoice,Modifier.size(48.dp),enabled = enabled) { Icon(Icons.Filled.Mic,"Dictate message",Modifier.size(19.dp)) }
                }
                val canSend=sending||enabled&&(value.isNotBlank()||hasFiles)
                val colors=MaterialTheme.colorScheme
                IconButton(if (sending) onStop else onSend,Modifier.size(48.dp).background(
                    if(sending)colors.errorContainer else if(canSend)colors.primary else colors.surfaceContainerHigh,MaterialTheme.shapes.medium),
                    enabled=canSend) {
                    Icon(if (sending) Icons.Filled.Stop else Icons.Outlined.Send, if (sending) "Stop response" else "Send message",
                        Modifier.size(20.dp),tint=if(sending)colors.onErrorContainer else if(canSend)colors.onPrimary else colors.onSurfaceVariant)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()){
            val fontScale=LocalDensity.current.fontScale
            // Below these actual inner widths, don't squeeze three controls next
            // to each other. Reserve a second row instead of losing a touch target.
            val stackActions=maxWidth<270.dp||(fontScale>=1.7f&&maxWidth<340.dp)
            val showDirectModes=!stackActions&&maxWidth>=302.dp&&fontScale<1.35f
            val showDirectThinking=showDirectModes&&maxWidth>=430.dp&&fontScale<1.2f
            val showDirectIcons=maxWidth>=396.dp&&fontScale<1.2f
            var commandsOpen by remember { mutableStateOf(false) }
            val focus=LocalFocusManager.current
            val keyboard=LocalSoftwareKeyboardController.current

            @Composable fun contextTarget(modifier:Modifier){
                Column(modifier.widthIn(min=48.dp).heightIn(min=48.dp).chatPane(12)
                    .testTag("chat-draft-scope").clickable(role=androidx.compose.ui.semantics.Role.Button,onClick=onContextScope)
                    .padding(horizontal=6.dp,vertical=4.dp),horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.Center){
                    Icon(Icons.Outlined.Layers,null,Modifier.size(17.dp),tint=MaterialTheme.colorScheme.secondary)
                    Text("Context",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurface)
                }
            }
            @Composable fun primaryControls(modifier:Modifier){
                Row(modifier.testTag("chat-composer-actions-scroll"),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    @Composable fun chip(label:String,icon:ImageVector,action:()->Unit,modifier:Modifier,
                        active:Boolean=false,tag:String=""){
                        val ink=if(active)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                        Row(modifier.heightIn(min=48.dp).chatPane(12,active)
                            .then(if(tag.isBlank())Modifier else Modifier.testTag(tag))
                            .clickable(enabled=enabled,role=androidx.compose.ui.semantics.Role.Button,onClick=action)
                            .padding(horizontal=4.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.Center){
                            if(showDirectIcons){
                                Icon(icon,null,Modifier.size(15.dp),tint=ink)
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(label,style=MaterialTheme.typography.labelMedium,color=ink,maxLines=2,
                                overflow=TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    chip(permissionLabel,Icons.Filled.Tune,onPermissions,Modifier.weight(if(showDirectModes)1.3f else 1f),
                        tag="chat-composer-permissions")
                    if(showDirectModes){
                        chip(if(planning)"Plan ✓"else"Plan",Icons.Filled.List,togglePlan,Modifier.weight(1f),active=planning)
                        if(showDirectThinking&&thinkingAvailability!=null)
                            ChatThinkingControl(thinkingAvailability,thinkingSelected,enabled,toggleThinking,
                                Modifier.weight(1.15f),compact=true)
                        chip("Tools",Icons.Outlined.ViewInAr,onActions,Modifier.weight(1f),active=toolsEnabled)
                    }
                }
            }
            @Composable fun commandsTarget(modifier:Modifier,wide:Boolean=false){
                Box(modifier){
                    val target=Modifier.then(if(wide)Modifier.fillMaxWidth()else Modifier.widthIn(min=56.dp))
                        .heightIn(min=48.dp).chatPane(12)
                        .testTag("chat-composer-menu").clickable(role=androidx.compose.ui.semantics.Role.Button){
                            focus.clearFocus(force=true);keyboard?.hide();commandsOpen=true
                        }.padding(horizontal=6.dp,vertical=4.dp)
                    if(wide)Row(target,verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(6.dp,Alignment.CenterHorizontally)){
                        Icon(Icons.Outlined.GridView,null,Modifier.size(17.dp),tint=MaterialTheme.colorScheme.secondary)
                        Text("Actions",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurface)
                    }else Column(target,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                        Icon(Icons.Outlined.GridView,null,Modifier.size(17.dp),tint=MaterialTheme.colorScheme.secondary)
                        Text("Actions",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurface)
                    }
                    DropdownMenu(expanded=commandsOpen,onDismissRequest={commandsOpen=false}){
                        @Composable fun command(label:String,icon:ImageVector,action:()->Unit,available:Boolean=enabled,
                            tag:String=""){
                            DropdownMenuItem(text={Text(label)},onClick={commandsOpen=false;action()},
                                leadingIcon={Icon(icon,null)},enabled=available,modifier=Modifier.then(if(tag.isBlank())Modifier else Modifier.testTag(tag)))
                        }
                        // Only expose primary modes here when they cannot fit the direct strip.
                        if(!showDirectModes){
                            command(if(planning)"Plan ✓"else"Plan",Icons.Filled.List,togglePlan)
                            if(thinkingAvailability!=null)DropdownMenuItem(
                                text={Column{
                                    Text(if(thinkingSelected&&thinkingAvailability.canToggle)"Thinking ✓"else"Thinking")
                                    Text(thinkingAvailability.shortReason,style=MaterialTheme.typography.labelSmall)
                                }},
                                onClick={commandsOpen=false;toggleThinking()},
                                leadingIcon={Icon(Icons.Outlined.Psychology,null)},
                                enabled=enabled&&thinkingAvailability.canToggle,
                                modifier=Modifier.testTag("chat-composer-thinking").semantics{
                                    stateDescription=thinkingAvailability.explanation
                                })
                            command("Tools",Icons.Outlined.ViewInAr,onActions)
                            Divider()
                        }
                        command("Recipes",Icons.Outlined.BookmarkBorder,onPromptRecipes,tag="chat-prompt-recipes-open")
                        command("Find",Icons.Outlined.Search,onFindMessages,available=true,tag="chat-find")
                        // The attachment tray handles files/skills; don't repeat those actions.
                        if(onMission!=null)command("Mission",Icons.Filled.AutoAwesome,onMission)
                        if(onTerminal!=null)command("Terminal",Icons.Outlined.Terminal,onTerminal)
                        command("Agents",Icons.Outlined.Group,onAgents)
                    }
                }
            }

            if(stackActions){
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        contextTarget(Modifier.weight(1f))
                        primaryControls(Modifier.weight(1.3f))
                    }
                    commandsTarget(Modifier.fillMaxWidth(),wide=true)
                }
            }else Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    contextTarget(Modifier.widthIn(min=56.dp))
                    primaryControls(Modifier.weight(1f))
                    commandsTarget(Modifier)
                }
                // Keep the existing Plan/Tools touch targets full-sized on phones.
                // On very narrow windows all modes remain in Actions; on wider
                // phones expose the thinking switch and its actual capability.
                if(showDirectModes&&!showDirectThinking&&thinkingAvailability!=null)
                    ChatThinkingControl(thinkingAvailability,thinkingSelected,enabled,toggleThinking,Modifier.fillMaxWidth())
            }
        }
    }
}

private fun historyGroup(epochMillis: Long): String {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = epochMillis }
    val sameDay = now.get(Calendar.YEAR) == target.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return "Today"
    val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (yesterday.get(Calendar.YEAR) == target.get(Calendar.YEAR) && yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)) return "Yesterday"
    val days = ((now.timeInMillis - target.timeInMillis) / 86_400_000L).toInt()
    return if (days in 2..7) "Previous 7 Days" else "Earlier"
}

private fun formatTime(epochMillis: Long): String = java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(epochMillis))

private fun formatCount(value: Long): String =
    if (value >= 1_000_000) String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    else if (value >= 1_000) String.format(Locale.US, "%.0fk", value / 1_000.0)
    else value.toString()

private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "Share AstraCode message"))
}

@Composable
private fun darkChatFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = MaterialTheme.colorScheme.onSurface,
    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
    cursorColor = MaterialTheme.colorScheme.onSurface,
    focusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    focusedLabelColor = MaterialTheme.colorScheme.onSurface,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
)
