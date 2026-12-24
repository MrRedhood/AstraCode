package com.astracode.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.delay

internal fun Context.openBrowser(url: String? = null) {
    val link = url?.let { BrowserAddress.parse(it)?.toASCIIString() }
    if(url!=null && com.astracode.connectors.AstraOfflineNetwork.enabled && !com.astracode.connectors.AstraOfflineNetwork.literalLoopback(link?.let{BrowserAddress.parse(it)?.host})){
        android.widget.Toast.makeText(this,"AstraOffline blocks external browser links",android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    if (url != null && link == null) {
        android.widget.Toast.makeText(this,"Only HTTPS or explicit loopback links are supported",android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    startActivity(Intent(this,BrowserActivity::class.java).putExtra("url",link))
}

class BrowserActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra("url")?.takeIf { BrowserAddress.parse(it) != null }
        setContent {
            AstraCodeTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        BrowserPane(initial = url, close = ::finish)
                    }
                }
            }
        }
    }
}

private class Page(val view: WebView) {
    var url by mutableStateOf("")
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var back by mutableStateOf(false)
    var forward by mutableStateOf(false)
    var loadingId by mutableIntStateOf(0)
    @Volatile var capture = false
    var log by mutableStateOf(listOf<String>())
    fun line(value: String) {
        if (!capture) return
        view.post { if (!dead && capture) log = (log + value.take(300)).takeLast(60) }
    }
    @Volatile var dead = false
    fun history() {
        back = view.canGoBack()
        forward = view.canGoForward()
    }
    fun dispose() {
        if (dead) return
        dead = true
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }
}

private class BrowserSession(val context: Context) {
    private var onlineLease:java.io.Closeable?=null
    @Synchronized private fun holdOnlineLease():Boolean{
        if(onlineLease!=null)return true
        return runCatching{onlineLease=com.astracode.connectors.AstraOfflineNetwork.beginExternal();true}.getOrDefault(false)
    }
    @Synchronized private fun releaseOnlineLease(){onlineLease?.close();onlineLease=null}
    private fun blockedResponse()=WebResourceResponse("text/plain","UTF-8",403,"AstraOffline",emptyMap(),java.io.ByteArrayInputStream("External request blocked by AstraOffline".toByteArray()))

    var main by mutableStateOf<Page?>(null)
    var popup by mutableStateOf<Page?>(null)
    var startupError by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)
    val current get() = popup ?: main

    fun closeWindow() {
        val window = popup ?: return
        popup = null
        window.dispose()
    }
    fun close() {
        closeWindow()
        main?.dispose()
        main = null
        releaseOnlineLease()
    }
    fun home() {
        close()
        notice = null
        startupError = false
    }
    fun open(url: String) {
        val address=BrowserAddress.parse(url)
        if(address==null){notice="Use a valid HTTPS or explicit loopback address";return}
        if(!holdOnlineLease()){notice="AstraOffline uses an inert local endpoint viewer instead of a WebView.";return}
        notice = null
        startupError = false
        val page = current?.takeUnless { it.dead } ?: runCatching { create() }.getOrNull()?.also { main = it }
        if (page == null) { startupError = true; releaseOnlineLease(); return }
        page.error = null
        page.busy = true
        page.url = url
        page.loadingId++
        page.view.loadUrl(url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(): Page {
        val view = WebView(context)
        val page = Page(view)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowContentAccess = false
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true)
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            safeBrowsingEnabled = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(view,false)
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView,r: WebResourceRequest): WebResourceResponse? {
                if(page.dead)return blockedResponse()
                if(r.url.scheme in setOf("http","https","ws","wss")){
                    if(com.astracode.connectors.AstraOfflineNetwork.enabled && !com.astracode.connectors.AstraOfflineNetwork.literalLoopback(r.url.host))return blockedResponse()
                    if(!com.astracode.connectors.AstraOfflineNetwork.enabled && !holdOnlineLease())return blockedResponse()
                }
                if (page.capture) page.line(r.method + " " + r.url.host + r.url.path.orEmpty().take(160))
                return null
            }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if(com.astracode.connectors.AstraOfflineNetwork.enabled&&!com.astracode.connectors.AstraOfflineNetwork.literalLoopback(r.url.host)){notice="AstraOffline blocks external navigation.";return true}
                if (!r.isForMainFrame) return false
                val next = BrowserAddress.parse(r.url.toString())
                if (next != null && (next.scheme == "https" ||
                        BrowserAddress.parse(page.url)?.scheme == "http")) return false
                notice = "This link needs an external app or an unsupported connection."
                return true
            }
            override fun onPageStarted(v: WebView, url: String, icon: Bitmap?) {
                if (page.dead || url == "about:blank") return
                if (BrowserAddress.parse(url) == null || (com.astracode.connectors.AstraOfflineNetwork.enabled&&!com.astracode.connectors.AstraOfflineNetwork.literalLoopback(BrowserAddress.parse(url)?.host))) {
                    v.stopLoading()
                    page.error = "Unsupported address"
                    page.busy = false
                    return
                }
                page.url = url
                page.loadingId++
                page.error = null
                page.busy = true
                page.history()
            }
            override fun doUpdateVisitedHistory(v: WebView, url: String, reload: Boolean) {
                if (page.dead) return
                if (BrowserAddress.parse(url) != null) page.url = url
                page.history()
            }
            override fun onPageFinished(v: WebView, url: String) {
                if (page.dead || v.url != url) return
                page.busy = false
                page.history()
                CookieManager.getInstance().flush()
            }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (page.dead || !r.isForMainFrame) return
                page.busy = false
                page.error = e.description.toString().take(150)
            }
            override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, e: WebResourceResponse) {
                if (page.dead || !r.isForMainFrame) return
                if (e.statusCode in listOf(403,405)) {
                    // Keep any site verification UI visible.
                    notice = "The website rejected this request (HTTP ${e.statusCode}). Complete any check below or retry later."
                    return
                }
                if (e.statusCode !in listOf(404,429,500,502,503,504)) return
                page.busy = false
                page.error = "Page unavailable (HTTP ${e.statusCode})"
            }
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                page.dispose()
                if (popup === page) popup = null else if (main === page) main = null
                startupError = main == null
                if(main==null&&popup==null)releaseOnlineLease()
                notice = "Web content stopped. Reopen the page."
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                if (page.capture) page.line("${msg.messageLevel()} · ${msg.lineNumber()} · " + cleaned(msg.message().take(250)))
                return true
            }
            override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, msg: Message): Boolean {
                if (page.dead || !gesture || popup != null || com.astracode.connectors.AstraOfflineNetwork.enabled) return false
                val transport = msg.obj as? WebView.WebViewTransport ?: return false
                val child = runCatching { create() }.getOrNull() ?: return false
                popup = child
                child.busy = true
                transport.webView = child.view
                msg.sendToTarget()
                return true
            }
            override fun onCloseWindow(window: WebView) {
                if (popup?.view === window) closeWindow()
            }
        }
        return page
    }
}

@Composable
internal fun BrowserPane(
    initial: String? = null,
    close: () -> Unit,
    backEnabled: Boolean = true,
) {
    val context = LocalContext.current
    var offline by remember{mutableStateOf(com.astracode.connectors.AstraOfflineNetwork.enabled)}
    DisposableEffect(context){
        val prefs=context.getSharedPreferences(com.astracode.connectors.AstraOfflineNetwork.PREFERENCES,Context.MODE_PRIVATE)
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,key->
            if(key==com.astracode.connectors.AstraOfflineNetwork.KEY)offline=com.astracode.connectors.AstraOfflineNetwork.enabled
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    if(offline){OfflineBrowserPane(initial,close,backEnabled);return}
    val focus = LocalFocusManager.current
    val session = remember(context,initial) { BrowserSession(context) }
    DisposableEffect(session) {
        initial?.let(session::open)
        onDispose { session.close() }
    }
    val page = session.current
    var dev by remember(page) { mutableStateOf(false) }
    DisposableEffect(page,dev) {
        page?.capture = dev
        onDispose { page?.capture = false; page?.log = emptyList() }
    }
    val address = page?.url.orEmpty()
    val origin = BrowserAddress.parse(address)?.rawAuthority
    val popup = session.popup != null
    var editing by remember(session) { mutableStateOf(false) }
    var text by remember(session) { mutableStateOf("") }
    var slow by remember(page,page?.loadingId) { mutableStateOf(false) }
    LaunchedEffect(page,page?.busy,page?.loadingId) {
        slow = false
        if (page?.busy == true) {
            delay(18000)
            slow = true
        } else if (page != null && page.error == null && address.isNotBlank()) {
            delay(6000)
            if (!page.dead && page.view.contentHeight == 0) {
                session.notice = "This page appears empty. Try Reload or update Android System WebView."
            }
        }
    }
    fun back() {
        when {
            editing -> editing = false
            page?.back == true -> page.view.goBack()
            popup -> session.closeWindow()
            page != null -> session.home()
            else -> close()
        }
    }
    fun go() {
        val link = BrowserAddress.input(text)
        if (link == null) { session.notice = "Enter a website or search term"; return }
        focus.clearFocus()
        editing = false
        session.open(link)
    }
    fun reload() {
        session.notice = null
        if (address.isEmpty()) session.home()
        else if (page?.error != null) session.open(address)
        else page?.view?.reload()
    }
    BackHandler(enabled = backEnabled) { back() }
    Column(Modifier.fillMaxSize().testTag("browser")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(::back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Back") }
            Text(origin ?: if (popup) "Opening window…" else "Browser",
                Modifier.weight(1f).clickable(enabled = !popup) { text = address; editing = true },
                maxLines = 1,overflow = TextOverflow.Ellipsis,style = MaterialTheme.typography.titleSmall)
            if (!popup) {
                IconButton({ page?.view?.goForward() },enabled = page?.forward == true) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward,"Forward")
                }
            }
            if (!popup && page != null) {
                IconButton({ dev = !dev }) { Icon(Icons.Outlined.Code,"Developer tools") }
                IconButton({ text = ""; editing = false; session.home() }) { Icon(Icons.Outlined.Home,"Browser home") }
            }
            if (page != null) IconButton(::reload) { Icon(Icons.Outlined.Refresh,"Reload") }
            IconButton({ if (popup) session.closeWindow() else close() }) {
                Icon(Icons.Outlined.Close,if (popup) "Close window" else "Close browser")
            }
        }
        if (!popup && (page == null || editing)) {
            OutlinedTextField(text,{ text = it.take(4096) },Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("browser-address"),
                singleLine = true, placeholder = { Text("Search Google or enter URL") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
                trailingIcon = { IconButton(::go) { Icon(Icons.AutoMirrored.Outlined.ArrowForward,"Go") } })
        }
        if (dev && page != null) WebLog(page.log) { page.log = emptyList() }
        if (page?.busy == true) LinearProgressIndicator(Modifier.fillMaxWidth())
        session.notice?.let { note ->
            Row(Modifier.fillMaxWidth().padding(start = 12.dp),verticalAlignment = Alignment.CenterVertically) {
                Text(note,Modifier.weight(1f),style = MaterialTheme.typography.bodySmall)
                IconButton({ session.notice = null }) { Icon(Icons.Outlined.Close,"Dismiss") }
            }
        }
        if (slow) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Still loading…",Modifier.padding(start = 12.dp).weight(1f))
            TextButton(::reload) { Text("Retry") }
            TextButton({ session.home() }) { Text("Home") }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (page != null && !page.dead) key(page) {
                AndroidView(factory = { page.view },modifier = Modifier.fillMaxSize())
            }
            if (session.startupError || page?.error != null) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                        Text("Couldn’t open the page",style = MaterialTheme.typography.titleLarge)
                        Text(page?.error ?: "Check that Android System WebView is installed and up to date.")
                        TextButton({ session.open(address.ifBlank { initial ?: BrowserAddress.input(text).orEmpty() }) }) { Text("Retry") }
                        TextButton({ session.home() }) { Text("Home") }
                    }
                }
            } else if (page == null) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text("Quick links",style = MaterialTheme.typography.titleMedium)
                    TextButton({ session.open("https://github.com/") }) { Text("GitHub") }
                    TextButton({ session.open("https://developer.android.com/") }) { Text("Android Developers") }
                }
            }
        }
    }
}

/** Strict managed offline mode must never instantiate a general networking WebView. */
@Composable
private fun OfflineBrowserPane(initial:String?,close:()->Unit,backEnabled:Boolean){
    var text by remember(initial){mutableStateOf(initial.orEmpty())}
    var selected by remember(initial){mutableStateOf(initial?.let(::astraLocalEndpoint)?.toASCIIString())}
    var error by remember(initial){mutableStateOf(if(initial!=null&&selected==null)"Only explicit supported loopback URLs are available while offline." else "")}
    fun open(){
        val endpoint=astraLocalEndpoint(text.trim())
        if(endpoint==null){error="AstraOffline blocks external navigation. Enter a local HTTP endpoint such as http://127.0.0.1:8080.";return}
        error="";selected=endpoint.toASCIIString()
    }
    BackHandler(enabled=backEnabled&&selected==null){close()}
    Column(Modifier.fillMaxSize().padding(12.dp).testTag("browser"),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            IconButton(close){Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Back")}
            Column(Modifier.weight(1f)){Text("Offline browser",style=MaterialTheme.typography.titleLarge);Note("Local static text only")}
            IconButton(close){Icon(Icons.Outlined.Close,"Close browser")}
        }
        Note("No general WebView, scripts, external redirects or subresources. Use a supported explicit loopback endpoint with a port.")
        OutlinedTextField(text,{text=it.take(2000)},modifier=Modifier.fillMaxWidth().testTag("browser-address"),
            singleLine=true,label={Text("Local endpoint")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,imeAction=ImeAction.Go),
            keyboardActions=KeyboardActions(onGo={open()}),trailingIcon={IconButton(::open){Icon(Icons.AutoMirrored.Outlined.ArrowForward,"Go")}})
        Button(::open,modifier=Modifier.fillMaxWidth().testTag("offline-browser-open")){Text("Open static local endpoint")}
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    }
    selected?.let{url->AstraLocalEndpointPreview(url){selected=null}}
}
