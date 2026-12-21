package com.astracode.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class WebChat(val host: String, val title: String) {
    QWEN("chat.qwen.ai","Qwen Web"),
    DEEPSEEK("chat.deepseek.com","DeepSeek Web");

    val id get() = "web-" + name.lowercase()
    val url get() = "https://$host/"
    fun allowed(url: String): Boolean = runCatching {
        val address = java.net.URI(url)
        address.scheme == "https" && address.userInfo == null && address.port in listOf(-1,443) &&
            (address.host == host || address.host == if (this == QWEN) "account.qwen.ai" else "accounts.deepseek.com")
    }.getOrDefault(false)
}

internal class WebExchange(val site: WebChat, val prompt: String) {
    val answer = CompletableDeferred<String>()
}

internal class WebBridge {
    private val lock = Mutex()
    var pending by mutableStateOf<WebExchange?>(null)
        private set
    val addresses = mutableMapOf<WebChat,String>()
    var browse by mutableStateOf<WebChat?>(null)
    suspend fun ask(site: WebChat, prompt: String) = lock.withLock {
        val request = WebExchange(site,cleaned(prompt))
        require(request.prompt.toByteArray().size <= 256 * 1024) { "Shorten the web request or use fewer skills." }
        pending = request
        try { request.answer.await() } finally { pending = null }
    }
}

// No Javascript interface, page evaluation, cookie reads, file access or automatic clipboard reads.
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebChatWindow(bridge: WebBridge) {
    val request = bridge.pending
    val site = request?.site ?: bridge.browse ?: return
    val context = LocalContext.current
    val clipboard = remember { requireNotNull(context.getSystemService(ClipboardManager::class.java)) }
    var preview by remember(request) { mutableStateOf(false) }
    var answer by remember(request) { mutableStateOf("") }
    var importing by remember(request) { mutableStateOf(false) }
    var warning by remember(site) { mutableStateOf("") }
    fun close() {
        bridge.browse = null
        request?.answer?.cancel()
    }
    val view = remember(site) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowContentAccess = false
            settings.allowFileAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            CookieManager.getInstance().setAcceptThirdPartyCookies(this,false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (!r.isForMainFrame) return false
                    if (site.allowed(r.url.toString())) return false
                    warning = "Outside sign-in or link blocked. Use Browser if sign-in needs another site."
                    return true
                }
                override fun onPageFinished(v: WebView, url: String) {
                    if (site.allowed(url)) bridge.addresses[site] = url
                }
            }
            loadUrl(bridge.addresses[site]?.takeIf(site::allowed) ?: site.url)
        }
    }
    DisposableEffect(view) { onDispose { view.stopLoading(); view.destroy() } }
    Dialog(onDismissRequest = { if (view.canGoBack()) view.goBack() else close() },
        properties = DialogProperties(usePlatformDefaultWidth = false,dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row {
                    TextButton({ view.loadUrl(site.url) }) { Text(site.title) }
                    TextButton({
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(site.url))) }
                            .onFailure { warning = "No browser available" }
                    }) { Text("Browser") }
                    Spacer(Modifier.weight(1f))
                    TextButton(::close) { Text(if (request == null) "Close" else "Stop") }
                }
                if (warning.isNotEmpty()) Note(warning)
                AndroidView({ view },Modifier.fillMaxWidth().weight(1f))
                if (request == null) Note("For tools and skills, close this view and send a task from AstraCode chat.")
                else Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceEvenly) {
                    OutlinedButton({ preview = true }) { Text("1 · Prompt") }
                    Button({ importing = true }) { Text("2 · Use reply") }
                }
            }
        }
        if (preview && request != null) AlertDialog(onDismissRequest = { preview = false },
            title = { Text("Review before sharing") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Copy, paste into " + site.title + " and send. Copy its full reply, then tap Use reply.")
                SelectionContainer { Text(request.prompt,style = MaterialTheme.typography.bodySmall) }
            } },confirmButton = { TextButton({
                clipboard.setPrimaryClip(ClipData.newPlainText("AstraCode prompt",request.prompt).apply {
                    description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE",true) }
                })
                preview = false
            }) { Text("Copy prompt") } })
        if (importing && request != null) {
            val call = remember(answer) { ToolCall.parse(answer) ?: AgentIntents.parse(answer) }
            AlertDialog(onDismissRequest = { importing = false },title = { Text("Review web reply") },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(answer,{ answer = it.take(120000) },maxLines = 9,label = { Text("Paste full reply") })
                    TextButton({
                        answer = clipboard.primaryClip?.getItemAt(0)?.text?.take(120000)?.toString().orEmpty()
                    }) { Text("Paste") }
                    Note(call?.let { "Requests " + it.tool.label + ". Your project permissions apply, including automatic actions." }
                        ?: "Use this as the model answer. No chat tool detected.")
                } },confirmButton = { TextButton({
                    importing = false
                    request.answer.complete(cleaned(answer.trim()))
                },enabled = answer.isNotBlank() && answer.trim() != request.prompt.trim()) {
                    Text(if (call != null) "Continue with tool" else "Use answer")
                } },dismissButton = { TextButton({ importing = false }) { Text("Back") } })
        }
    }
}
