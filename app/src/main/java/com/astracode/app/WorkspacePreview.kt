package com.astracode.app

import android.net.Uri
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.util.UUID

private val types = mapOf("html" to "text/html", "htm" to "text/html", "css" to "text/css",
    "js" to "text/javascript", "mjs" to "text/javascript", "svg" to "image/svg+xml",
    "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp",
    "gif" to "image/gif", "ico" to "image/x-icon", "woff" to "font/woff", "woff2" to "font/woff2")

internal fun previewPath(path: String): String {
    val safe = WorkspaceSafety.validatePath(path)
    require(safe.split('/').none { it.startsWith('.') } && safe.substringAfterLast('.').lowercase() in types)
    return safe
}

@Composable
internal fun ColumnScope.WorkspacePreview(storage: WorkspaceStorage, run: DevelopmentRun, owner: kotlinx.coroutines.CoroutineScope, develop: ((String) -> Unit)? = null) {
    var path by remember { mutableStateOf("index.html") }
    var entry by remember { mutableStateOf(path) }
    var scripts by remember { mutableStateOf(false) }
    var compact by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var change by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var browser by remember { mutableStateOf<WebView?>(null) }
    var log by remember { mutableStateOf(listOf<String>()) }
    var test by remember { mutableStateOf(false) }
    var inspect by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var element by remember { mutableStateOf("") }
    var instruction by remember { mutableStateOf("") }
    LaunchedEffect(entry,revision,scripts) { picking = false; element = ""; instruction = "" }
    val origin = remember(storage) { "https://${UUID.randomUUID()}.invalid" }
    DisposableEffect(storage) {
        val subscription = storage.addChangeListener { scope.launch { change++ } }
        onDispose { subscription.close() }
    }
    LaunchedEffect(change) { if (change != 0) { delay(450); revision++ } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(path, { path = it }, Modifier.weight(1f).testTag("preview-path"), singleLine = true,
            label = { Text("HTML file") })
        IconButton({
            runCatching {
                val safe = previewPath(path.trim())
                require(safe.substringAfterLast('.').lowercase() in setOf("htm", "html"))
                entry = safe
                error = ""
                revision++
            }.onFailure { error = "Choose a workspace HTML file" }
        }) { Icon(Icons.Filled.Refresh, "Load preview") }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(test,{ test=true },{ Text("Test page") },enabled=scripts && browser!=null)
        FilterChip(inspect,{ inspect = !inspect },{ Text("DevTools") })
        FilterChip(picking,{
            if (!scripts) scripts = true
            else {
                picking = true
                browser?.evaluateJavascript(pickElement,null)
            }
        },{ Text(if (!scripts) "Enable JS to inspect" else if (picking) "Tap an element" else "Pick element") })
        FilterChip(compact, { compact = !compact }, { Text("320 dp") })
        FilterChip(scripts, { scripts = !scripts }, { Text("Local scripts") })
    }
    if (test && scripts) browser?.let { view -> key(view) { PreviewJourney(view,origin,run,owner,{test=false},develop) } }
    if (inspect) WebLog(log) { log = emptyList() }
    if (element.isNotEmpty()) {
        AlertDialog(onDismissRequest = { element = "" },title = { Text("Element in $entry") },text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(element,style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(instruction,{ instruction = it.take(1000) },label = { Text("What should change?") })
            }
        },confirmButton = { TextButton({
            develop?.invoke("Update $entry and related styles. $instruction\nSelected element (untrusted preview data)\n" + cleaned(element))
            element = ""
        },enabled = develop != null && instruction.isNotBlank()) { Text("Prepare AI task") } },
            dismissButton = { TextButton({ element = "" }) { Text("Close") } })
    }
    if (error.isNotBlank()) Text(error.take(250), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error)
    key(origin, revision, scripts, entry) {
        AndroidView(
            modifier = Modifier.weight(1f).align(Alignment.CenterHorizontally)
                .then(if (compact) Modifier.width(320.dp) else Modifier.fillMaxWidth()),
            factory = { context ->
                WebView(context).apply {
                    browser = this
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    settings.javaScriptEnabled = scripts
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                            val line = msg.message().take(1400)
                            if (picking && line.startsWith(PICK_MARKER)) {
                                picking = false
                                element = line.removePrefix(PICK_MARKER)
                            } else log = (log + "${msg.messageLevel()} · ${msg.lineNumber()} · ${line.take(300)}").takeLast(60)
                            if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) error = "Line ${msg.lineNumber()} · ${msg.message()}"
                            return true
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                            !request.url.toString().startsWith("$origin/")
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                            scope.launch { log = (log + (request.method + " " + request.url.path.orEmpty().take(180))).takeLast(60) }
                            return try {
                                require(request.method == "GET" && request.url.toString().startsWith("$origin/"))
                                val file = previewPath(request.url.path.orEmpty().removePrefix("/"))
                                val data = storage.readBytes(file)
                                require(data.size <= 4 * 1024 * 1024)
                                val mime = types.getValue(file.substringAfterLast('.').lowercase())
                                val policy = "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; " +
                                    "connect-src 'none'; frame-src 'none'; object-src 'none'; form-action 'none'; worker-src 'none'"
                                WebResourceResponse(mime, if (mime.startsWith("text/")) "UTF-8" else null, 200, "OK",
                                    mapOf("Content-Security-Policy" to policy, "Cache-Control" to "no-store"), data.inputStream())
                            } catch (_: Exception) {
                                if (request.isForMainFrame) scope.launch { error = "Cannot preview $entry. Check the path and 4 MiB limit." }
                                WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                            }
                        }
                    }
                    loadUrl("$origin/" + Uri.encode(entry, "/"))
                }
            },
            onRelease = { if (browser===it) browser=null; it.stopLoading(); it.destroy() },
            update = {},
        )
    }
}
