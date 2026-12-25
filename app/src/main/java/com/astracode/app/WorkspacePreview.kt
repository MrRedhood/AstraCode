package com.astracode.app

import android.net.Uri
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.ArrowForward
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.ui.theme.glass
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
    var pathError by remember { mutableStateOf("") }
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
    var viewportMenu by remember { mutableStateOf(false) }
    var toolsMenu by remember { mutableStateOf(false) }
    var confirmScripts by remember { mutableStateOf(false) }
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    LaunchedEffect(entry,revision,scripts) { picking = false; element = ""; instruction = "" }
    val origin = remember(storage) { "https://${UUID.randomUUID()}.invalid" }
    DisposableEffect(storage) {
        val subscription = storage.addChangeListener { scope.launch { change++ } }
        onDispose { subscription.close() }
    }
    LaunchedEffect(change) { if (change != 0) { delay(450); revision++ } }
    fun loadPreview(){
        runCatching{
            val safe=previewPath(path.trim())
            require(safe.substringAfterLast('.').lowercase() in setOf("htm","html"))
            entry=safe
            path=safe
            pathError=""
            error=""
            revision++
        }.onFailure{pathError="Choose a workspace-relative .html or .htm file, not a website URL."}
        // Submission (even rejected validation) releases the soft keyboard so
        // the error and restore/preview controls are visible on a small screen.
        focus.clearFocus(force=true)
        keyboard?.hide()
    }
    fun openMenu(open:()->Unit){
        focus.clearFocus(force=true)
        keyboard?.hide()
        open()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp).glass(radius=16).padding(10.dp),
        verticalArrangement=Arrangement.spacedBy(6.dp)){
        OutlinedTextField(path,{path=it;pathError=""},Modifier.fillMaxWidth().testTag("preview-path"),singleLine=true,
            isError=pathError.isNotBlank(),label={Text("Workspace HTML file")},
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,imeAction=ImeAction.Go),
            keyboardActions=KeyboardActions(onGo={loadPreview()}),trailingIcon={
                IconButton(::loadPreview,Modifier.size(48.dp).testTag("preview-load")){
                    val changed=path.trim()!=entry
                    Icon(if(changed)Icons.Outlined.ArrowForward else Icons.Filled.Refresh,if(changed)"Load preview" else "Reload preview")
                }
            })
        if(pathError.isNotBlank())Text(pathError,Modifier.testTag("preview-path-error"),
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
        if(path.trim()!=entry)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("Current preview: $entry · new path not applied",Modifier.weight(1f).testTag("preview-unapplied-path"),
                style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines=3,overflow=TextOverflow.Ellipsis)
            TextButton({path=entry;pathError="";focus.clearFocus(force=true);keyboard?.hide()},
                Modifier.heightIn(min=48.dp).testTag("preview-restore-path")){Text("Restore path")}
        }
        Text("Workspace files only · Network blocked · "+(if(scripts)"JS on" else "JS off"),
            Modifier.testTag("preview-isolation-status"),style=MaterialTheme.typography.labelSmall,
            color=MaterialTheme.colorScheme.secondary)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.weight(1f)){
                OutlinedButton({openMenu{viewportMenu=true}},Modifier.fillMaxWidth().heightIn(min=48.dp)
                    .testTag("preview-viewport-picker").semantics{stateDescription=if(compact)"Viewport: 320 dp maximum" else "Viewport: Fit width"},
                    contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){
                    Text(if(compact)"320 dp" else "Fit width",Modifier.weight(1f))
                    Icon(Icons.Outlined.ExpandMore,"Choose viewport",Modifier.size(18.dp))
                }
                DropdownMenu(expanded=viewportMenu,onDismissRequest={viewportMenu=false},modifier=Modifier.widthIn(max=300.dp)){
                    DropdownMenuItem(text={Text("Fit available width")},onClick={viewportMenu=false;compact=false},
                        modifier=Modifier.testTag("preview-viewport-fit"))
                    DropdownMenuItem(text={Text("Narrow · 320 dp maximum")},onClick={viewportMenu=false;compact=true},
                        modifier=Modifier.testTag("preview-viewport-narrow"))
                }
            }
            Box(Modifier.weight(1f)){
                OutlinedButton({openMenu{toolsMenu=true}},Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("preview-tools"),
                    contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){
                    Text("Preview tools",Modifier.weight(1f))
                    Icon(Icons.Outlined.MoreVert,null,Modifier.size(18.dp))
                }
                DropdownMenu(expanded=toolsMenu,onDismissRequest={toolsMenu=false},modifier=Modifier.widthIn(max=300.dp)){
                    DropdownMenuItem(text={Text("Developer tools")},onClick={toolsMenu=false;inspect=true},
                        modifier=Modifier.testTag("preview-devtools"))
                    DropdownMenuItem(text={Text(if(scripts)"Disable local scripts" else "Enable local scripts")},onClick={
                        toolsMenu=false
                        if(scripts){scripts=false;test=false;error=""}else confirmScripts=true
                    },modifier=Modifier.testTag("preview-script-toggle"))
                    DropdownMenuItem(text={Text("Test page")},onClick={toolsMenu=false;test=true},
                        enabled=scripts&&browser!=null,modifier=Modifier.testTag("preview-test-page"))
                    DropdownMenuItem(text={Text(if(picking)"Cancel pick & reload" else "Pick element")},onClick={
                        toolsMenu=false
                        if(picking){
                            // Reload removes the already armed DOM click listener.
                            picking=false
                            error=""
                            revision++
                        }else{
                            picking=true
                            browser?.evaluateJavascript(pickElement,null)
                        }
                    },enabled=scripts&&browser!=null,modifier=Modifier.testTag("preview-pick-element"))
                    if(!scripts)Text("Enable trusted local scripts to test or inspect elements.",Modifier.padding(12.dp),
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if(picking)Text("Tap a page element · reload to cancel",Modifier.testTag("preview-pick-active"),
            style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
    }
    if(confirmScripts)AlertDialog(onDismissRequest={confirmScripts=false},
        title={Text("Enable trusted project scripts?")},
        text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())){
            Text("Only enable JavaScript for workspace files you trust. Scripts can interact with this preview page; network loads, native file access and content access remain disabled. Test and element inspection require scripts. This choice lasts only while the preview is open.")
        }},
        confirmButton={TextButton({confirmScripts=false;error="";scripts=true},Modifier.testTag("preview-enable-scripts")){Text("Enable scripts")}},
        dismissButton={TextButton({confirmScripts=false},Modifier.testTag("preview-cancel-scripts")){Text("Cancel")}})
    if(test&&scripts)browser?.let{view->key(view){PreviewJourney(view,origin,run,owner,{test=false},develop)}}
    if(inspect)AlertDialog(onDismissRequest={inspect=false},title={Text("Developer tools")},
        text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            Note("Local requests and console messages from this preview.")
            WebLog(log){log=emptyList()}
        }},confirmButton={TextButton({inspect=false},Modifier.testTag("preview-close-devtools")){Text("Close")}})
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
                .then(if (compact) Modifier.width(320.dp) else Modifier.fillMaxWidth()).testTag("workspace-preview-webview"),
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
