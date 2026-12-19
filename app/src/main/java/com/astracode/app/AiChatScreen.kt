@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.astracode.app

import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.AutoAwesome
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.ensureActive
import android.content.Context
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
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
import com.astracode.connectors.AiRequestCancelledException
import com.astracode.connectors.AiModelCapabilities
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.AiTokenUsage
import com.astracode.connectors.WorkspaceAiAssistant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale
import java.util.Calendar

private data class ChatSlashCommand(val name: String, val description: String)

private val CHAT_SLASH_COMMANDS = listOf(
    ChatSlashCommand("/help", "Show available commands"),
    ChatSlashCommand("/new", "Start a new conversation"),
    ChatSlashCommand("/models", "Choose an AI provider and model"),
    ChatSlashCommand("/provider", "Manage provider connection"),
    ChatSlashCommand("/history", "Open conversation history"),
    ChatSlashCommand("/settings", "Open AI workspace settings"),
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

internal fun expandChatSlashCommand(raw: String): String? {
    val trimmed = raw.trim()
    val command = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
    val arguments = trimmed.substringAfter(' ', "").trim()
    val instruction = CHAT_AI_COMMAND_INSTRUCTIONS[command] ?: return null
    if (arguments.isBlank()) return null
    return instruction + "\n\n" + arguments
}

internal fun parseChatMarkdown(content: String): AnnotatedString {
    val builder = AnnotatedString.Builder()
    appendChatMarkdown(builder, content, 0, content.length)
    return builder.toAnnotatedString()
}

private fun appendChatMarkdown(
    builder: AnnotatedString.Builder,
    source: String,
    start: Int,
    end: Int,
) {
    var index = start
    while (index < end) {
        val strongDelimiter = when {
            index + 2 <= end && source.startsWith("**", index) -> "**"
            index + 2 <= end && source.startsWith("__", index) -> "__"
            else -> null
        }
        if (strongDelimiter != null) {
            val closing = source.indexOf(strongDelimiter, index + 2)
            if (closing > index + 2 && closing + 2 <= end) {
                builder.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                appendChatMarkdown(builder, source, index + 2, closing)
                builder.pop()
                index = closing + 2
                continue
            }
        }

        val delimiter = source[index]
        if (delimiter == '*' || delimiter == '_') {
            val closing = source.indexOf(delimiter, index + 1)
            val underscoreIsPartOfWord = delimiter == '_' &&
                index > start && index + 1 < end &&
                source[index - 1].isLetterOrDigit() && source[index + 1].isLetterOrDigit()
            val closingUnderscoreIsPartOfWord = delimiter == '_' &&
                closing > index && closing + 1 < end &&
                source[closing - 1].isLetterOrDigit() && source[closing + 1].isLetterOrDigit()
            if (closing > index + 1 && closing < end &&
                !underscoreIsPartOfWord && !closingUnderscoreIsPartOfWord
            ) {
                builder.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                appendChatMarkdown(builder, source, index + 1, closing)
                builder.pop()
                index = closing + 1
                continue
            }
        }

        builder.append(source[index])
        index++
    }
}

/** A late disk read must never replace a new edit or cross conversations. */
internal class ChatDrafts(thread: String? = null, initial: String = "") {
    var current by mutableStateOf(thread)
        private set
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
        if (thread == current) text.value = ""
    }
}

@Composable
internal fun AiChatScreen(
    activeWorkspaceId: String,
    initialPrompt: String = "",
    assistant: WorkspaceAiAssistant,
    conversationStore: AiConversationStore,
    preferences: android.content.SharedPreferences,
    onOpenWorkspacePlanner: () -> Unit,
    shelf: ExtensionShelf? = null,
    onManageAgents: (() -> Unit)? = null,
    draftStore: ChatDrafts? = null,
    onClose: () -> Unit = {},
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()

    DisposableEffect(assistant) {
        onDispose { assistant.cancelActiveRequests() }
    }

    var route by remember(activeWorkspaceId) { mutableStateOf(ChatRoute.read(preferences)) }
    var showKeyDialog by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var sendJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var workers by remember(activeWorkspaceId) { mutableStateOf(emptyList<ChatAgent>()) }
    val compare = workers.isNotEmpty()
    var showTeam by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<AiConversationMessage?>(null) }
    var showAttachmentTray by remember { mutableStateOf(false) }
    var showSkills by remember(activeWorkspaceId) { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameValue by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<AiConversationThread?>(null) }
    var deleteTarget by remember { mutableStateOf<AiConversationThread?>(null) }

    var currentThread by remember(activeWorkspaceId) { mutableStateOf<AiConversationThread?>(null) }
    var messages by remember(activeWorkspaceId) { mutableStateOf(emptyList<AiConversationMessage>()) }
    var history by remember(activeWorkspaceId) { mutableStateOf(emptyList<AiConversationThread>()) }
    var historySearch by remember(activeWorkspaceId) { mutableStateOf("") }
    var historyLoading by remember { mutableStateOf(false) }
    val drafts = draftStore ?: remember(activeWorkspaceId) {
        ChatDrafts(preferences.getString("active_ai_thread_" + activeWorkspaceId, null), initialPrompt)
    }
    val disk = remember(activeWorkspaceId, preferences) { DraftRecovery(context, preferences, activeWorkspaceId) }
    val draft by drafts.text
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
    var streamedText by remember { mutableStateOf("") }
    var activityStatus by remember { mutableStateOf("") }
    var activityEvents by remember { mutableStateOf(emptyList<String>()) }
    var usage by remember { mutableStateOf<AiTokenUsage?>(null) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) updateDraft((draft.trimEnd() + " " + spoken).trimStart())
    }
    val slashSuggestions = remember(draft) {
        val token = draft.takeIf { it.startsWith("/") && !it.contains('\n') }
            ?.takeIf { value -> value.none { character -> character.isWhitespace() } }
        val query = token?.removePrefix("/") ?: ""
        if (token == null) emptyList() else CHAT_SLASH_COMMANDS
            .filter { it.name.removePrefix("/").startsWith(query, ignoreCase = true) }
            .take(6)
    }


    suspend fun openThread(thread: AiConversationThread) {
        if (isSending) return
        threadGeneration++
        val generation = threadGeneration
        opening = true
        val loaded = try {
            withContext(Dispatchers.IO) { conversationStore.loadMessages(thread.id) }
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
        route = ChatRoute.read(preferences, thread.id)
        workers = emptyList()
        usage = null
        activityEvents = emptyList()
        activityStatus = ""
        currentThread = thread
        messages = loaded
        streamedText = ""
        chatError = null
        preferences.edit().putString("active_ai_thread_" + activeWorkspaceId, thread.id).apply()
        drawerState.close()
    }

    fun refreshHistory(query: String = historySearch) {
        historyLoading = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { conversationStore.listThreads(activeWorkspaceId, query) }
            }
            if (query == historySearch) {
                result.onSuccess { history = it }
                    .onFailure { chatError = it.message ?: "Conversation history could not be loaded." }
                historyLoading = false
            }
        }
    }

    fun createNewConversation() {
        if (isSending) return
        threadGeneration++
        opening = false
        if (currentThread == null) updateDraft("")
        drafts.select(null)
        currentThread = null
        messages = emptyList()
        streamedText = ""
        usage = null
        chatError = null
        activityStatus = ""
        workers = emptyList()
        activityEvents = emptyList()
        preferences.edit().remove("active_ai_thread_" + activeWorkspaceId).apply()
        scope.launch { drawerState.close() }
    }


    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val result = runCatching { withContext(Dispatchers.IO) { readTextDocument(context, uri) } }
                result.onSuccess { attachment ->
                    updateDraft((draft.trimEnd() + "\n\n[Attached text: " + attachment.first + "]\n" + attachment.second).trimStart())
                    chatError = null
                }.onFailure { chatError = it.message ?: "The selected document could not be read." }
            }
        }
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

    LaunchedEffect(historySearch, activeWorkspaceId, drawerState.currentValue) {
        if (drawerState.isOpen) {
            delay(180)
            refreshHistory(historySearch)
        }
    }


    LaunchedEffect(messages.size, streamedText.length / 128, isSending) {
        val count = messages.size + if (streamedText.isNotBlank() || isSending) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    suspend fun sendCurrentMessage() {
        val raw = draft.trim()
        if (raw.isBlank() || isSending || opening) return
        val commandName = raw.substringBefore(' ').lowercase(Locale.ROOT)
        if (raw.startsWith("/")) {
            when (commandName) {
                "/help" -> {
                    updateDraft("")
                    chatError = "Commands: /help, /new, /models, /provider, /history, /settings, /explain, /review, /fix, /tests"
                    return
                }
                "/new" -> {
                    updateDraft("")
                    createNewConversation()
                    chatError = "Started a new conversation."
                    return
                }
                "/models", "/model" -> {
                    updateDraft("")
                    showModelSheet = true
                    return
                }
                "/provider" -> {
                    updateDraft("")
                    showKeyDialog = true
                    return
                }
                "/history" -> {
                    updateDraft("")
                    historySearch = ""
                    refreshHistory("")
                    scope.launch { drawerState.open() }
                    return
                }
                "/settings" -> {
                    updateDraft("")
                    onOpenWorkspacePlanner()
                    return
                }
            }
        }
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
            chatError = "Keep a message and its attachments under 30,000 characters."
            return
        }
        val selected = route
        val provider = selected.provider
        val model = selected.model
        val local = selected.cli
        val team = if (compare) workers else emptyList()
        val baseUrl = preferences.getString("base_url_" + provider.id, "").orEmpty()
        if (team.isEmpty() && local == null) {
            if (!runCatching { assistant.hasApiKey(provider) }.getOrDefault(false)) {
                showKeyDialog = true
                return
            }
            if (model.isBlank()) {
                showModelSheet = true
                return
            }
        }
        if (team.any { agent -> agent.route.cli == null &&
                !runCatching { assistant.hasApiKey(agent.route.provider) }.getOrDefault(false) }) {
            chatError = "Connect every selected provider or update your team."
            return
        }
        if (((local != null && team.isEmpty()) || team.any { it.route.cli != null }) && !PhoneRuntime.granted(context)) {
            chatError = "Connect Termux under Tools → Toolchains first."
            return
        }
        val safePrompt = AiSecretRedactor.redact(requestPrompt).content
        val question = shelf?.withSkills(safePrompt) ?: safePrompt
        val actualId = if (team.isEmpty()) selected.id else "team"
        val actualModel = if (team.isEmpty()) selected.modelLabel else team.joinToString { it.role }.take(200)
        val workspaceId = activeWorkspaceId
        isSending = true
        chatError = null
        streamedText = ""
        activityStatus = "Preparing request…"
        activityEvents = emptyList()
        usage = null
        updateDraft("")
        val startedAt = System.currentTimeMillis()

        try {
            val thread = currentThread ?: withContext(Dispatchers.IO) {
                conversationStore.createThread(workspaceId, safePrompt.take(80))
            }
            drafts.select(thread.id)
            currentThread = thread
            selected.persist(preferences, thread.id)
            preferences.edit().putString("active_ai_thread_" + workspaceId, thread.id).apply()
            val retry = messages.lastOrNull()?.takeIf {
                it.threadId == thread.id && it.role == AiConversationRole.USER && it.content == safePrompt
            }
            val historyContext = withContext(Dispatchers.IO) {
                conversationStore.buildHistoryContext(thread.id, retryingMessage = retry?.id)
            }
            val userMessage = retry ?: withContext(Dispatchers.IO) {
                conversationStore.appendMessage(
                    threadId = thread.id,
                    role = AiConversationRole.USER,
                    content = safePrompt,
                    providerId = actualId,
                    modelId = actualModel,
                    estimatedInputTokens = safePrompt.toByteArray(Charsets.UTF_8).size.toLong() / 4L,
                )
            }
            if (retry == null) messages = messages + userMessage

            assistant.beginOperation()
            val response = when {
                team.isNotEmpty() -> {
                    activityStatus = "Comparing " + team.size + " agents"
                    val linux = preferences.getBoolean("cli_debian", false)
                    compareAgents(team, { activityEvents = it }) { worker ->
                        val destination = worker.route
                        val prompt = "Respond as ${worker.role}.\n$question"
                        val cli = destination.cli
                        if (cli != null) {
                            PhoneRuntime.ask(context, cli, linux, destination.model, cliPrompt(historyContext, prompt))
                        } else withContext(Dispatchers.IO) {
                            assistant.sendChatMessage(destination.provider, destination.model, worker.baseUrl,
                                historyContext, prompt)
                        }
                    }
                }
                local != null -> {
                    activityStatus = "Waiting for " + local.title
                    PhoneRuntime.ask(context, local, preferences.getBoolean("cli_debian", false), model,
                        cliPrompt(historyContext, question))
                }
                else -> kotlinx.coroutines.coroutineScope {
                    val channel = Channel<AiStreamEvent>(64)
                    val collector = launch {
                        for (event in channel) {
                            when (event) {
                                is AiStreamEvent.TextDelta -> streamedText = (streamedText + event.text).takeLast(64_000)
                                is AiStreamEvent.Status -> activityStatus = event.message
                                is AiStreamEvent.ToolStarted -> activityEvents = (activityEvents + event.name).takeLast(8)
                                is AiStreamEvent.ToolFinished -> Unit
                                is AiStreamEvent.Usage -> usage = event.usage
                            }
                        }
                    }
                    collector.invokeOnCompletion { channel.cancel() }
                    try {
                        withContext(Dispatchers.IO) {
                            assistant.sendChatMessage(provider, model, baseUrl,
                                AiSecretRedactor.redact(historyContext).content, question) { event ->
                                ensureActive()
                                channel.trySendBlocking(event)
                            }
                        }
                    } finally {
                        channel.close()
                        collector.join()
                    }
                }
            }
            val assistantMessage = withContext(Dispatchers.IO) {
                conversationStore.appendMessage(
                    threadId = thread.id,
                    role = AiConversationRole.ASSISTANT,
                    content = response,
                    providerId = actualId,
                    modelId = actualModel,
                    durationMillis = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    estimatedInputTokens = safePrompt.toByteArray(Charsets.UTF_8).size.toLong() / 4L,
                )
            }
            messages = messages + assistantMessage
            currentThread = withContext(Dispatchers.IO) { conversationStore.getThread(thread.id) } ?: thread
            streamedText = ""
            activityStatus = "Response complete"
            refreshHistory()
        } catch (cancelled: AiRequestCancelledException) {
            updateDraft(raw)
            streamedText = ""
            chatError = cancelled.message ?: "The AI request was cancelled."
            activityStatus = "Request cancelled"
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            updateDraft(raw)
            streamedText = ""
            activityStatus = if (local != null) "Reply detached. The CLI may still finish in Termux." else "Stopped"
            throw cancelled
        } catch (error: Exception) {
            updateDraft(raw)
            streamedText = ""
            chatError = error.message ?: "The AI request did not complete."
            if (streamedText.isBlank()) activityStatus = "Request failed"
        } finally {
            isSending = false
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isSending,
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
                    onSearch = { historySearch = it },
                    onNew = { createNewConversation() },
                    onClose = { scope.launch { drawerState.close() } },
                    onOpen = { thread -> scope.launch { openThread(thread) } },
                    onRename = { thread ->
                        renameTarget = thread
                        renameValue = thread.title
                        showRenameDialog = true
                    },
                    onDelete = { deleteTarget = it },
                    onWorkspacePlan = onOpenWorkspacePlanner,
                    draftRecovery = disk.enabled,
                    recoveryError = disk.failed,
                    onDraftRecovery = { disk.enable(it, drafts.current, draft) },
                )
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
            ChatTopBar(
                providerName = if (compare) "Team" else route.label,
                modelName = if (compare) "${workers.size} agents" else route.modelLabel,
                enabled = !isSending && !opening,
                title = currentThread?.title ?: "Chat Stream",
                onSelectModel = { showModelSheet = true },
                onSettings = onOpenWorkspacePlanner,
                onProviderSettings = { showKeyDialog = true },
                onClose = onClose,
            )
            Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.7.dp)

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (messages.isEmpty() && !isSending && chatError == null) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(top = 36.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("What are you building?", style = MaterialTheme.typography.titleLarge)
                            TextButton(onClick = onOpenWorkspacePlanner) { Text("Plan a workspace change") }
                        }
                    }
                }
                items(messages, key = { it.id }) { message ->
                    ChatMessageItem(
                        message = message,
                        providerName = message.providerId?.let {
                            if (it == "team") "Team" else ChatRoute.cli(it)?.title ?: AiProvider.fromId(it).displayName
                        } ?: "AstraCode",
                        onCopy = {
                            clipboard.setText(AnnotatedString(message.content))
                            chatError = "Message copied."
                        },
                        onShare = { shareText(context, message.content) },
                        onEdit = {
                            if (!isSending) {
                                updateDraft(message.content)
                                chatError = "Editing a copy. Send to add a new turn."
                            }
                        },
                        onDelete = {
                            if (!isSending) deleting = message
                        },
                    )
                }
                if (isSending && streamedText.isBlank()) {
                    item(key = "thinking-indicator") {
                        ThinkingRow(status = activityStatus.ifBlank { "Thinking…" })
                    }
                }
                if (streamedText.isNotBlank()) {
                    item(key = "streaming-response") {
                        StreamingMessage(providerName = route.label, modelName = route.modelLabel, text = streamedText)
                    }
                }
                if (activityEvents.isNotEmpty() || activityStatus.isNotBlank() || usage != null) {
                    item(key = "activity-metrics") { ActivityTray(activityStatus, activityEvents, usage) }
                }
            }

            chatError?.let { message ->
                Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(message, color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f).heightIn(max = 96.dp)
                                .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(10.dp))
                        IconButton({ chatError = null }) { Icon(Icons.Filled.Close, "Dismiss chat notice") }
                    }
                }
            }

            if (showAttachmentTray) {
                Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickChip("Attach text", Icons.Filled.Description) {
                        showAttachmentTray = false
                        documentPicker.launch(arrayOf("text/*", "application/json", "application/xml", "application/yaml"))
                    }
                    if (shelf != null) QuickChip("Skills", Icons.Filled.AutoAwesome) {
                        showAttachmentTray = false
                        showSkills = true
                    }
                    QuickChip("Dictate", Icons.Filled.Mic) {
                        showAttachmentTray = false
                        runCatching {
                            voice.launch(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
                        }.onFailure { chatError = "Install a speech recognizer to dictate messages." }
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
            ChatComposer(
                value = draft,
                enabled = !isSending && !opening,
                onValueChange = ::updateDraft,
                onAttach = { showAttachmentTray = !showAttachmentTray },
                onSend = { showAttachmentTray = false; sendJob = scope.launch { sendCurrentMessage() } },
                onStop = { assistant.cancelActiveRequests(); sendJob?.cancel() },
                sending = isSending,
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton({ showModelSheet = true }, enabled = !isSending && !opening) { Text("Models") }
                TextButton({ showTeam = true }, enabled = !isSending && !opening) { Text(if (compare) "Team on" else "Team") }
                TextButton({ scope.launch { historySearch = ""; refreshHistory(""); drawerState.open() } },
                    enabled = !isSending && !opening) { Text("History") }
            }
        }
    }

    if (showModelSheet || showKeyDialog) {
        ChatModels(route, preferences, assistant, showKeyDialog,
            onSelect = { chosen ->
                route = chosen
                route.persist(preferences, currentThread?.id)
                showKeyDialog = false
                showModelSheet = false
                workers = emptyList()
                chatError = null
            },
            onDismiss = { showKeyDialog = false; showModelSheet = false })
    }
    if (showSkills && shelf != null) ProjectSkillPicker(shelf) { showSkills = false }
    if (showTeam) {
        ChatTeamPicker(preferences, route, workers,
            manage = onManageAgents?.let { open -> { showTeam = false; open() } },
            onSelect = { workers = it; showTeam = false; chatError = null },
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
                        runCatching { withContext(Dispatchers.IO) { conversationStore.renameThread(target.id, renameValue) } }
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
            onDismissRequest = { deleteTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Delete conversation?", color = MaterialTheme.colorScheme.onSurface) },
            text = { Text("This permanently deletes the conversation and its stored messages.", color = MaterialTheme.colorScheme.onSurfaceVariant) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { conversationStore.deleteThread(target.id) } }
                            .onSuccess {
                                drafts.remove(target.id)
                                if (currentThread?.id == target.id) createNewConversation()
                                refreshHistory("")
                                preferences.edit().remove("chat_route_" + target.id).remove("chat_model_" + target.id).apply()
                                deleteTarget = null
                            }.onFailure { chatError = it.message ?: "Conversation could not be deleted." }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.onSurface) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ChatTopBar(
    enabled: Boolean,
    title: String,
    providerName: String,
    modelName: String,
    onSelectModel: () -> Unit,
    onSettings: () -> Unit,
    onProviderSettings: () -> Unit,
    onClose: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.Filled.Close, "Close AI chat") }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Surface(onSelectModel, enabled = enabled, shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.testTag("chat-active-model")) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$providerName · $modelName", Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Filled.ExpandMore, "Switch model", Modifier.size(18.dp))
                }
            }
        }
        IconButton(onProviderSettings, enabled = enabled) { Icon(Icons.Filled.Key, "Provider connection") }
        IconButton(onSettings, enabled = enabled) { Icon(Icons.Filled.Tune, "AI settings") }
    }
}

@Composable
private fun HistoryDrawer(
    threads: List<AiConversationThread>,
    currentThreadId: String?,
    search: String,
    loading: Boolean,
    onSearch: (String) -> Unit,
    onNew: () -> Unit,
    onClose: () -> Unit,
    onOpen: (AiConversationThread) -> Unit,
    onRename: (AiConversationThread) -> Unit,
    onDelete: (AiConversationThread) -> Unit,
    onWorkspacePlan: () -> Unit,
    draftRecovery: Boolean,
    recoveryError: Boolean,
    onDraftRecovery: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).statusBarsPadding().navigationBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.ChatBubbleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.width(9.dp))
            Text("Conversations", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Button(
                onClick = onNew,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.background),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("New", fontSize = 12.sp)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Close history", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Divider(color = MaterialTheme.colorScheme.outlineVariant)
        OutlinedTextField(
            value = search,
            onValueChange = onSearch,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            singleLine = true,
            placeholder = { Text("Search chats & code…", color = MaterialTheme.colorScheme.outline) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            colors = darkChatFieldColors(),
        )
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally).size(20.dp), color = MaterialTheme.colorScheme.onSurface, strokeWidth = 2.dp)
        }
        if (!loading && threads.isEmpty()) {
            Text("No conversations in this workspace yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(18.dp))
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val grouped = threads.groupBy { historyGroup(it.updatedAtEpochMillis) }
            val order = listOf("Today", "Yesterday", "Previous 7 Days", "Earlier")
            order.forEach { group ->
                val values = grouped[group].orEmpty()
                if (values.isNotEmpty()) {
                    item(key = "group-" + group) {
                        Text(group.uppercase(Locale.getDefault()), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 4.dp))
                    }
                    items(values, key = { it.id }) { thread ->
                        var menuExpanded by remember(thread.id) { mutableStateOf(false) }
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (thread.id == currentThreadId) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                                .combinedClickable(onClick = { onOpen(thread) }, onLongClick = { menuExpanded = true })
                                .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (thread.id == currentThreadId) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface))
                            } else {
                                Icon(Icons.Filled.ChatBubbleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(thread.title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(thread.messageCount.toString() + " messages · " + formatTime(thread.updatedAtEpochMillis), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                            Box {
                                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = "Conversation options", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menuExpanded = false; onRename(thread) })
                                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menuExpanded = false; onDelete(thread) })
                                }
                            }
                        }
                    }
                }
            }
        }
        Divider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Recover drafts", style = MaterialTheme.typography.labelLarge)
                    if (recoveryError) Note("Couldn’t update saved drafts")
                    else if (draftRecovery) Note("Encrypted for 7 days · Turn off to clear")
                }
                androidx.compose.material3.Switch(draftRecovery, onDraftRecovery,
                    modifier = Modifier.testTag("chat-draft-recovery"))
            }
            Surface(onClick = onWorkspacePlan, color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Code, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("Workspace change plan", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ChatMessageItem(
    message: AiConversationMessage,
    providerName: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember(message.id) { mutableStateOf(false) }
    val isUser = message.role == AiConversationRole.USER
    if (isUser) {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("You  ·  " + formatTime(message.createdAtEpochMillis), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            Box {
                Surface(
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(0.86f).combinedClickable(onClick = {}, onLongClick = { menuExpanded = true }),
                ) {
                    Text(message.content, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) }, onClick = { menuExpanded = false; onEdit() })
                    DropdownMenuItem(text = { Text("Copy") }, leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) }, onClick = { menuExpanded = false; onCopy() })
                    DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) }, onClick = { menuExpanded = false; onShare() })
                    DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.DeleteOutline, contentDescription = null) }, onClick = { menuExpanded = false; onDelete() })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                message.estimatedInputTokens?.let { Text("~" + it + " tokens", color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.labelSmall) }
                Icon(Icons.Filled.Check, contentDescription = "Saved", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Box(Modifier.size(27.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(providerName + " · AstraCode", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(message.modelId.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Message options", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text("Copy message") }, leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) }, onClick = { menuExpanded = false; onCopy() })
                        DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) }, onClick = { menuExpanded = false; onShare() })
                    }
                }
            }
            MessageBody(message.content)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                message.durationMillis?.let { Text(String.format(Locale.getDefault(), "%.1f s", it / 1000.0), color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.labelSmall) }
                message.estimatedInputTokens?.let { Text("~" + it + " input tokens", color = MaterialTheme.colorScheme.outline, style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
}

@Composable
private fun MessageBody(content: String) {
    val codeBlock = Regex("\\x60\\x60\\x60([A-Za-z0-9_+.-]*)\\s*\\n([\\s\\S]*?)\\x60\\x60\\x60")
    val matches = codeBlock.findAll(content).toList()
    if (matches.isEmpty()) {
        Text(parseChatMarkdown(content), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var cursor = 0
        matches.forEach { match ->
            if (match.range.first > cursor) {
                Text(parseChatMarkdown(content.substring(cursor, match.range.first).trim()), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            }
            CodeMessageCard(language = match.groupValues[1].ifBlank { "code" }, code = match.groupValues[2].trimEnd())
            cursor = match.range.last + 1
        }
        if (cursor < content.length) Text(parseChatMarkdown(content.substring(cursor).trim()), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CodeMessageCard(language: String, code: String) {
    val clipboard = LocalClipboardManager.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Code, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
                Text(language, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { clipboard.setText(AnnotatedString(code)) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy code", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(15.dp))
                }
            }
            Text(code, color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(13.dp))
        }
    }
}

@Composable
private fun StreamingMessage(providerName: String, modelName: String, text: String) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Box(Modifier.size(27.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
                }
            }
            Text(providerName + " · " + modelName, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
        MessageBody(text)
    }
}

@Composable
private fun ThinkingRow(status: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(17.dp), strokeWidth = 2.dp)
        Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ActivityTray(status: String, events: List<String>, usage: AiTokenUsage?) {
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (status.isNotBlank()) ActivityPill(status, Icons.Filled.Psychology)
        events.takeLast(5).forEach { ActivityPill(it, Icons.Filled.CheckCircle) }
        usage?.totalTokens?.let { ActivityPill(it.toString() + " total tokens", Icons.Filled.Check) }
        usage?.estimatedCostUsd?.let { ActivityPill(String.format(Locale.US, "$%.5f", it), Icons.Filled.Tune) }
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
private fun ChatComposer(
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onAttach: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    sending: Boolean,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(24.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 7.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            IconButton(onClick = onAttach, enabled = enabled, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Add, contentDescription = "Attach text or dictate", tint = MaterialTheme.colorScheme.onSurface)
            }
            Box(modifier = Modifier.weight(1f).heightIn(min = 40.dp, max = 108.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isBlank()) Text("Message or /command", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag("ai-chat-composer"),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.onSurface),
                    maxLines = 4,
                )
            }
            if (sending) {
                IconButton(onClick = onStop, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Filled.Stop, contentDescription = "Stop response", tint = MaterialTheme.colorScheme.onSurface)
                }
            } else {
                Surface(onClick = onSend, enabled = enabled && value.isNotBlank(), shape = CircleShape, color = if (value.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(42.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.ArrowUpward, contentDescription = "Send message", tint = if (value.isNotBlank()) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.outline)
                    }
                }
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

internal fun readTextDocument(context: Context, uri: Uri): Pair<String, String> {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        ?: "attached-document.txt"
    val stream = context.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Android could not open the selected document")
    val bytes = stream.use { input ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= 24 * 1024) { "Text attachments are limited to 24 KiB." }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }
    val content = bytes.toString(Charsets.UTF_8)
    require('\u0000' !in content) { "The selected file does not appear to be a text document." }
    val safeContent = AiSecretRedactor.redact(content).content
    require(safeContent.isNotBlank()) { "The selected document is empty." }
    return name to safeContent
}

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
