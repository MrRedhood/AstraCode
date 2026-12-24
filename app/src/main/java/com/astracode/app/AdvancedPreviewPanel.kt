package com.astracode.app

import android.graphics.Bitmap
import android.net.Uri
import android.webkit.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

@Composable
internal fun Bench.advancedPreviewPanel(privateProject:Boolean,onWebView:(WebView?)->Unit={}){
    var mode by remember(run.workspace){mutableStateOf("Web")}
    var path by remember(run.workspace){mutableStateOf("index.html")}
    var opened by remember(run.workspace){mutableStateOf<String?>(null)}
    var device by remember(run.workspace){mutableStateOf(previewDevices[1])}
    var dark by remember(run.workspace){mutableStateOf(false)}
    var locale by remember(run.workspace){mutableStateOf("")}
    var revision by remember{mutableIntStateOf(0)}
    XStudioCard("AstraPreview","Local live application preview and device configuration",Icons.Outlined.Preview){
        choices(listOf("Web","Android"),mode){mode=it;opened=null;path=if(it=="Web")"index.html" else "app/src/main/res/layout/activity_main.xml"}
        OutlinedTextField(path,{path=it.take(300)},singleLine=true,enabled=idle,
            modifier=Modifier.fillMaxWidth().testTag("advanced-preview-path"),label={Text(if(mode=="Web")"HTML entry" else "Layout / drawable XML")})
        if(!privateProject){Note("Use a private project for local preview.");return@XStudioCard}
        task("Open local preview",path.isNotBlank()){
            val selected=if(mode=="Web")advancedPreviewPath(path.trim()) else androidPreviewPath(path.trim())
            if(mode=="Web")require(selected.substringAfterLast('.').lowercase() in setOf("html","htm")){"Choose a local HTML page"}
            authorize(ChatTool.READ,"Preview $selected and supported local resources")
            withContext(Dispatchers.IO){requireNotNull(projectText(storage,selected))}
            opened=selected;revision++
            "Opened local preview source $selected."
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            previewDevices.forEach{preset->FilterChip(device==preset,{device=preset},{Text(preset.title)},modifier=Modifier.testTag("advanced-viewport-"+preset.id))}
        }
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Icon(Icons.Outlined.Smartphone,null,tint=MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)){
                Text("${device.width} × ${device.height} dp",style=MaterialTheme.typography.titleMedium)
                Text("${device.density}× density profile · "+if(device.width>device.height)"Landscape" else "Portrait",
                    style=MaterialTheme.typography.bodySmall)
            }
            FilterChip(dark,{dark=!dark},{Text(if(dark)"Dark" else "Light")})
        }
        Note("Viewport and theme are preview settings, not a virtual Android device or guarantee of OS resource resolution. Density sets native drawable sampling; WebView reports its actual device pixel ratio.")
        if(mode=="Android")OutlinedTextField(locale,{locale=it.take(35)},label={Text("Locale qualifier, e.g. hi or en-US")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            task("Save preview configuration",opened!=null){
                val value=PreviewProfile(requireNotNull(opened),device.id,dark,locale,mode)
                requireNotNull(PreviewProfile.decode(value.encode()))
                withContext(Dispatchers.IO){records.save(advancedPreviewSlot,value.encode())}
                "Saved local path, viewport, theme and locale. Scripts and page state are not persisted."
            }
            task("Restore configuration"){
                val saved=withContext(Dispatchers.IO){requireNotNull(PreviewProfile.decode(records.read(advancedPreviewSlot))){"No saved preview"}}
                authorize(ChatTool.READ,"Open saved preview "+saved.entry)
                withContext(Dispatchers.IO){requireNotNull(projectText(storage,saved.entry))}
                mode=saved.kind;path=saved.entry;opened=saved.entry
                device=previewDevices.first{it.id==saved.device};dark=saved.dark;locale=saved.locale;revision++
                "Restored local preview settings."
            }
        }
    }
    if(!privateProject)return
    val entry=opened?:return
    key(run.workspace,entry,mode){
        if(mode=="Web")advancedWebPanel(entry,device,dark,revision,onWebView)
        else advancedAndroidPanel(entry,device,dark,locale,revision)
    }
}

private val advancedPreviewMime=mapOf(
    "html" to "text/html","htm" to "text/html","css" to "text/css","js" to "text/javascript","mjs" to "text/javascript",
    "svg" to "image/svg+xml","jpg" to "image/jpeg","jpeg" to "image/jpeg","png" to "image/png","webp" to "image/webp",
    "gif" to "image/gif","ico" to "image/x-icon","woff" to "font/woff","woff2" to "font/woff2"
)
private const val advancedCsp="default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; connect-src 'none'; frame-src 'none'; object-src 'none'; form-action 'none'; worker-src 'none'; media-src 'none'; base-uri 'none'"
private fun blockedPreview()=WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),ByteArrayInputStream(byteArrayOf()))
private class IsolatedPreviewWebView(context:android.content.Context):WebView(context){
    private val lifecycle=PreviewRenderLifecycle()
    fun lostRenderer(){lifecycle.markLost()}
    fun releasePreview(){lifecycle.close({stopLoading()},{destroy()})}
}
private data class PreviewCssDraft(val path:String,val before:String,val draft:String)
private data class DomPreviewItem(val index:Int,val tag:String,val description:String,val properties:String)

private suspend fun previewEvaluate(browser:WebView,expression:String):String=
    withTimeout(8000){
        suspendCancellableCoroutine{continuation->
            browser.evaluateJavascript(expression){result->if(continuation.isActive)continuation.resume(result.orEmpty())}
        }
    }
private fun matchingPreviewPage(view:WebView,host:String,entry:String):Boolean{
    val uri=Uri.parse(view.url.orEmpty())
    return uri.scheme=="https"&&uri.host==host&&uri.port==-1&&uri.path.orEmpty().removePrefix("/")==entry
}

@Composable
private fun Bench.advancedWebPanel(entry:String,device:PreviewDevice,dark:Boolean,requestedRevision:Int,onWebView:(WebView?)->Unit){
    val scope=rememberCoroutineScope()
    val storage=run.storage
    val origin=remember(storage,entry){"https://"+UUID.randomUUID()+".invalid"}
    val host=origin.substringAfter("https://")
    val tracked=remember(storage,entry){ConcurrentHashMap<String,String>()}
    var view by remember{mutableStateOf<WebView?>(null)}
    var scripts by remember(requestedRevision){mutableStateOf(false)}
    var reload by remember{mutableIntStateOf(0)}
    var change by remember{mutableIntStateOf(0)}
    var loadedGeneration by remember{mutableStateOf<Any?>(null)}
    var rendererFailed by remember(requestedRevision){mutableStateOf(false)}
    var readRevoked by remember(requestedRevision){mutableStateOf(false)}
    var mainDigest by remember{mutableStateOf<String?>(null)}
    var formProposal by remember{mutableStateOf<PreviewFormState?>(null)}
    var failedGeneration by remember{mutableStateOf<Pair<Any,String>?>(null)}
    var logs by remember{mutableStateOf<List<String>>(emptyList())}
    var dom by remember{mutableStateOf<List<DomPreviewItem>>(emptyList())}
    var selected by remember{mutableIntStateOf(-1)}
    var expression by remember{mutableStateOf("document.title")}
    var cssPath by remember{mutableStateOf("")}
    var css by remember{mutableStateOf<PreviewCssDraft?>(null)}
    var cssShown by remember{mutableStateOf<PreviewCssDraft?>(null)}
    val visibleDraft=css
    val appliedCss=cssShown
    // Readiness belongs to the exact recreated WebView configuration, not a
    // delayed effect from the preceding viewport or stylesheet.
    val generation=remember(reload,scripts,requestedRevision,device,dark,cssShown){Any()}
    val fault=if(rendererFailed)"Preview renderer stopped" else failedGeneration?.takeIf{it.first===generation}?.second.orEmpty()
    val ready=loadedGeneration===generation&&view!=null&&!rendererFailed&&fault.isBlank()
    DisposableEffect(storage,entry){
        val subscription=storage.addChangeListener{scope.launch{change++}}
        onDispose{subscription.close()}
    }
    LaunchedEffect(change){if(change!=0){delay(350);reload++}}
    // App-managed saves emit direct change events. Also check a small set of
    // previously rendered resources for ordinary external tool writes.
    LaunchedEffect(storage,entry){
        while(isActive){
            delay(3000)
            if(ChatTool.READ !in run.enabled())continue
            val changed=withContext(Dispatchers.IO){
                tracked.entries.toList().take(32).fold(false){result,resource->
                    val next=runCatching{
                        findWorkspaceEntry(storage,resource.key)?.let{it.sizeBytes.toString()+":"+it.modifiedAt}.orEmpty()
                    }.getOrDefault("")
                    val altered=next!=resource.value
                    if(altered)tracked.replace(resource.key,resource.value,next)
                    result||altered
                }
            }
            if(changed)reload++
        }
    }
    LaunchedEffect(visibleDraft){
        if(cssShown!=visibleDraft){delay(250);cssShown=visibleDraft;reload++}
    }
    LaunchedEffect(generation){if(!rendererFailed){dom=emptyList();selected=-1;formProposal=null}}
    LaunchedEffect(storage,entry,requestedRevision){
        while(isActive){
            if(ChatTool.READ !in run.enabled()){readRevoked=true;scripts=false;break}
            delay(600)
        }
    }
    if(readRevoked){XStudioCard("Preview paused","Project read permission is disabled",Icons.Outlined.Preview){
        Note("The local browser has been closed. Re-enable project read and leave/reopen this preview explicitly.")
    };return}
    XStudioCard("Live web viewport","Actual local WebView · scripts off by default",Icons.Outlined.Language){
        OutlinedButton({if(rendererFailed){rendererFailed=false;scripts=false};reload++},modifier=Modifier.fillMaxWidth(),enabled=idle){
            Icon(Icons.Outlined.Refresh,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text("Reload")
        }
        if(!scripts)OutlinedButton({
            val reviewedView=view?:return@OutlinedButton
            action("Enable local scripts"){
                require(gate.review("Enable trusted project JavaScript?",
                    "Run this project's own scripts in a local preview. External resource requests and file/content access are blocked, not an Android firewall. Only enable code you trust.", "Enable scripts"))
                check(view===reviewedView&&loadedGeneration===generation&&!rendererFailed&&!readRevoked&&ChatTool.READ in enabled()){
                    "Preview changed while awaiting approval; review the current preview again."
                }
                scripts=true
                "Trusted local scripts enabled for this preview session."
            }
        },modifier=Modifier.fillMaxWidth().testTag("advanced-preview-enable-scripts"),enabled=idle&&!rendererFailed&&ready){
            Text("Enable local scripts")
        }else OutlinedButton({scripts=false},modifier=Modifier.fillMaxWidth().testTag("advanced-preview-disable-scripts"),enabled=idle){
            Text("Disable scripts")
        }
        Text(if(ready)"Loaded · $entry" else if(fault.isNotBlank())fault else "Loading local preview",
            style=MaterialTheme.typography.labelLarge,color=if(fault.isNotBlank())MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        if(!ready&&fault.isBlank())LinearProgressIndicator(Modifier.fillMaxWidth())
        if(rendererFailed)Note("Renderer lost. Tap Reload to open a new local preview with project scripts disabled.")
        else BoxWithConstraints(Modifier.fillMaxWidth().height(410.dp).clip(RoundedCornerShape(14.dp))
            .border(1.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment=Alignment.Center){
            val scale=minOf(maxWidth.value/device.width,maxHeight.value/device.height,1f).coerceAtLeast(.1f)
            key(generation){
                Layout(content={
                    AndroidView(modifier=Modifier.testTag("advanced-preview-render"),factory={context->
                        IsolatedPreviewWebView(context).apply{
                            view=this;mainDigest=null;onWebView(this)
                            settings.allowFileAccess=false;settings.allowContentAccess=false
                            settings.blockNetworkLoads=true;settings.cacheMode=WebSettings.LOAD_NO_CACHE
                            settings.safeBrowsingEnabled=false // synthetic private preview origin only
                            importantForAutofill=android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this,false)
                            settings.javaScriptEnabled=scripts;settings.javaScriptCanOpenWindowsAutomatically=false
                            settings.domStorageEnabled=false;settings.databaseEnabled=false
                            settings.setGeolocationEnabled(false);settings.setSupportMultipleWindows(false)
                            settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.mediaPlaybackRequiresUserGesture=true
                            settings.useWideViewPort=true;settings.loadWithOverviewMode=false
                            setDownloadListener{_,_,_,_,_->}
                            webChromeClient=object:WebChromeClient(){
                                override fun onConsoleMessage(message:ConsoleMessage):Boolean{
                                    if(view===this@apply)logs=(logs+(message.messageLevel().name+" · "+message.lineNumber()+" · "+cleaned(message.message()).take(300))).takeLast(60)
                                    return true
                                }
                                override fun onPermissionRequest(request:PermissionRequest){request.deny()}
                            }
                            webViewClient=object:WebViewClient(){
                                override fun shouldOverrideUrlLoading(v:WebView,request:WebResourceRequest)=
                                    request.url.scheme!="https"||request.url.host!=host||request.url.port!=-1||request.url.userInfo!=null
                                override fun shouldInterceptRequest(v:WebView,request:WebResourceRequest):WebResourceResponse{
                                    return try{
                                        val uri=request.url
                                        require(uri.scheme=="https"&&uri.host==host&&uri.port==-1&&uri.userInfo==null&&request.method=="GET"&&ChatTool.READ in run.enabled())
                                        val file=advancedPreviewPath(uri.path.orEmpty().removePrefix("/"))
                                        require(previewResourceAllowed(entry,file))
                                        val ext=file.substringAfterLast('.').lowercase()
                                        val mime=advancedPreviewMime.getValue(ext)
                                        var bytes=advancedPreviewResource(storage,entry,file)
                                        if(request.isForMainFrame&&file==entry){val digest=contentId(bytes);scope.launch{if(view===v)mainDigest=digest}}
                                        val fingerprint=findWorkspaceEntry(storage,file)?.let{it.sizeBytes.toString()+":"+it.modifiedAt}.orEmpty()
                                        synchronized(tracked){if(tracked.size<32||tracked.containsKey(file))tracked[file]=fingerprint}
                                        val changed=appliedCss
                                        if(ext=="css"&&changed?.path==file)bytes=changed.draft.toByteArray()
                                        if(ext in setOf("html","htm"))bytes=themedPreviewDocument(bytes.toString(Charsets.UTF_8),dark).toByteArray()
                                        WebResourceResponse(mime,if(mime.startsWith("text/")||ext=="svg")"UTF-8" else null,200,"OK",
                                            mapOf("Content-Security-Policy" to advancedCsp,"Cache-Control" to "no-store","X-Content-Type-Options" to "nosniff"),bytes.inputStream())
                                    }catch(_:Exception){
                                        if(request.isForMainFrame)scope.launch{if(view===v){failedGeneration=generation to "Cannot load selected local page"}}
                                        blockedPreview()
                                    }
                                }
                                override fun onPageFinished(v:WebView,url:String){if(view===v&&failedGeneration?.first!==generation&&!rendererFailed)loadedGeneration=generation}
                                override fun onReceivedError(v:WebView,request:WebResourceRequest,error:WebResourceError){
                                    if(request.isForMainFrame&&view===v&&!rendererFailed){failedGeneration=generation to "Local preview load failed"}
                                }
                                override fun onRenderProcessGone(v:WebView,detail:RenderProcessGoneDetail):Boolean{
                                    (v as? IsolatedPreviewWebView)?.lostRenderer()
                                    if(view===v){rendererFailed=true;scripts=false;loadedGeneration=null;mainDigest=null;formProposal=null;dom=emptyList()}
                                    return true // Compose removes the failed view; onRelease destroys the instance exactly once.
                                }
                            }
                            loadUrl("$origin/"+Uri.encode(entry,"/"))
                        }
                    },onRelease={if(view===it){view=null;onWebView(null)};it.releasePreview()},update={})
                }){measurables,constraints->
                    val width=device.width.dp.roundToPx();val height=device.height.dp.roundToPx()
                    val child=measurables.single().measure(Constraints.fixed(width,height))
                    layout((width*scale).toInt().coerceIn(constraints.minWidth,constraints.maxWidth),(height*scale).toInt().coerceIn(constraints.minHeight,constraints.maxHeight)){
                        child.placeWithLayer(0,0){scaleX=scale;scaleY=scale;transformOrigin=TransformOrigin(0f,0f)}
                    }
                }
            }
        }
    }
    XStudioCard("DOM inspector & console","Actual element counts, styles and local JavaScript diagnostics",Icons.Outlined.Terminal){
        if(!scripts)Note("Enable trusted project JavaScript to inspect DOM or run supported read-only debugging expressions.")
        OutlinedButton({
            val browser=view?:return@OutlinedButton
            browser.evaluateJavascript("""(function(){return JSON.stringify(Array.from(document.querySelectorAll('*')).slice(0,120).map(function(e,i){var r=e.getBoundingClientRect(),s=getComputedStyle(e);return [i,e.tagName,(e.id||'').slice(0,60),(e.className&&typeof e.className==='string'?e.className:'').slice(0,60),Math.round(r.width)+'x'+Math.round(r.height),s.display,s.color,s.fontSize];}));})()"""){raw->
                if(view!==browser)return@evaluateJavascript
                dom=runCatching {
                    val payload=JSONTokener(raw.take(90000)).nextValue() as String
                    val array=JSONArray(payload)
                    List(minOf(array.length(),120)){i->
                        val item=array.getJSONArray(i)
                        DomPreviewItem(item.getInt(0),cleaned(item.getString(1)).take(60),
                            cleaned(item.getString(2)+" "+item.getString(3)).take(120),
                            cleaned((4..7).joinToString(" · "){item.getString(it)}).take(300))
                    }
                }.getOrDefault(emptyList())
            }
        },enabled=scripts&&ready&&view!=null){Text("Inspect rendered DOM")}
        dom.take(60).forEach{element->
            Surface(shape=RoundedCornerShape(8.dp),color=if(selected==element.index)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface){
                TextButton({
                    selected=element.index
                    view?.evaluateJavascript("(function(){var e=document.querySelectorAll('*')[${element.index}];if(e){e.scrollIntoView({block:'center'});e.style.outline='3px solid #ef8a49';}})()",null)
                },modifier=Modifier.fillMaxWidth(),enabled=scripts&&ready){
                    Column(Modifier.fillMaxWidth()){
                        Text(element.tag+" "+element.description)
                        Text(element.properties,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if(dom.size>60)Note("First 60 rendered nodes shown.")
        Row(Modifier.horizontalScroll(rememberScrollState())){
            advancedPreviewConsoleExpressions.forEach{item->TextButton({expression=item},enabled=scripts){Text(item)}}
        }
        OutlinedTextField(expression,{expression=it.take(80)},label={Text("Read-only expression or arithmetic")},enabled=scripts,modifier=Modifier.fillMaxWidth())
        OutlinedButton({
            val active=view?:return@OutlinedButton
            if(!allowedPreviewExpression(expression)){logs=(logs+"Expression not allowed").takeLast(60);return@OutlinedButton}
            active.evaluateJavascript(expression){raw->if(view===active)logs=(logs+"> "+expression+" = "+cleaned(raw.orEmpty()).take(400)).takeLast(60)}
        },enabled=scripts&&ready&&view!=null){Text("Evaluate expression")}
        TextButton({logs=emptyList()}){Text("Clear console")}
        if(logs.isEmpty())Note("No console output captured.")
        else Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
            Column(Modifier.fillMaxWidth().heightIn(max=210.dp).verticalScroll(rememberScrollState()).padding(10.dp)){
                logs.forEach{Text(it,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
            }
        }
        Note("The console supports listed read-only expressions and bounded arithmetic, not arbitrary debugging programs.")
    }
    XStudioCard("Preview test state","Save reviewed checkbox, radio, slider and single-select state locally",Icons.Outlined.Save){
        Note("Only simple visible controls with stable unique IDs are supported. No text/password/hidden inputs, cookies, credentials, authentication state, selected option values, or form submission is captured. Restore changes preview DOM properties only; it does not dispatch application events.")
        task("Inspect test controls",scripts&&ready&&view!=null&&mainDigest!=null){
            val browser=requireNotNull(view);check(matchingPreviewPage(browser,host,entry)){"Return to the selected preview page first"}
            authorize(ChatTool.READ,"Inspect safe fixture control values in "+entry)
            val digest=requireNotNull(mainDigest)
            check(withContext(Dispatchers.IO){contentId(requireNotNull(projectText(storage,entry)).toByteArray())}==digest){"Reload the changed source before capturing test state"}
            val raw=previewEvaluate(browser,previewFormCaptureScript)
            check(view===browser&&matchingPreviewPage(browser,host,entry)){"Preview changed during capture"}
            val json=JSONTokener(raw.take(12000)).nextValue() as? String?:error("No control state available")
            require(json!="[]"){"No supported visible fixture controls with stable IDs were found"}
            val controls=PreviewFormState.controls(json)
            formProposal=PreviewFormState(entry,digest,controls)
            "${controls.size} supported fixture controls captured in draft; no state saved."
        }
        formProposal?.let{state->
            state.controls.forEach{control->
                ListItem(headlineContent={Text(control.id)},supportingContent={Text(control.kind+" · "+control.value)})
            }
            task("Save reviewed test state",scripts&&ready){
                val browser=requireNotNull(view)
                check(matchingPreviewPage(browser,host,entry)&&mainDigest==state.digest){"Preview source changed"}
                check(withContext(Dispatchers.IO){contentId(requireNotNull(projectText(storage,entry)).toByteArray())}==state.digest)
                check(gate.review("Save local test state?",entry+"\n"+state.controls.joinToString("\n"){it.id+" · "+it.kind+" = "+it.value},"Save test state"))
                check(view===browser&&matchingPreviewPage(browser,host,entry)&&mainDigest==state.digest&&ChatTool.READ in enabled())
                check(withContext(Dispatchers.IO){contentId(requireNotNull(projectText(storage,entry)).toByteArray())}==state.digest)
                withContext(Dispatchers.IO){records.save(advancedPreviewFormSlot,state.encode())}
                formProposal=null
                "Saved ${state.controls.size} reviewed test controls in encrypted project records."
            }
            TextButton({formProposal=null}){Text("Discard captured state")}
        }
        task("Restore test state",scripts&&ready&&view!=null&&mainDigest!=null){
            val state=withContext(Dispatchers.IO){requireNotNull(PreviewFormState.decode(records.read(advancedPreviewFormSlot))){"No saved test state"}}
            val browser=requireNotNull(view)
            check(state.entry==entry&&state.digest==mainDigest&&matchingPreviewPage(browser,host,entry)){"Saved state belongs to another exact preview source"}
            check(withContext(Dispatchers.IO){contentId(requireNotNull(projectText(storage,entry)).toByteArray())}==state.digest){"Reload changed source first"}
            authorize(ChatTool.READ,"Restore saved test controls in "+entry)
            check(gate.review("Restore local test state?",entry+"\n"+state.controls.joinToString("\n"){it.id+" = "+it.value},"Restore controls"))
            check(view===browser&&state.digest==mainDigest&&matchingPreviewPage(browser,host,entry)&&ChatTool.READ in enabled())
            check(withContext(Dispatchers.IO){contentId(requireNotNull(projectText(storage,entry)).toByteArray())}==state.digest)
            val applied=previewEvaluate(browser,previewFormRestoreScript(state)).toIntOrNull()?.takeIf{it in 0..state.controls.size}?:error("Could not verify restored controls")
            "Restored $applied of ${state.controls.size} supported test controls; unmatched controls unchanged."
        }
        task("Delete saved test state"){
            check(gate.review("Delete stored preview test state?","Only the encrypted local test-control snapshot is deleted.","Delete state"))
            withContext(Dispatchers.IO){records.save(advancedPreviewFormSlot,emptyMap())}
            formProposal=null
            "Local test state removed."
        }
    }

    XStudioCard("CSS live editor","Draft replaces a linked local stylesheet in preview only",Icons.Outlined.Edit){
        OutlinedTextField(cssPath,{cssPath=it.take(300);css=null},singleLine=true,label={Text("Linked CSS path")},enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-preview-css-path"))
        task("Load stylesheet",cssPath.isNotBlank()){
            val file=advancedPreviewPath(cssPath.trim())
            require(file.endsWith(".css",true)&&previewResourceAllowed(entry,file)){"Choose a CSS file under this page's preview root"}
            authorize(ChatTool.READ,file)
            val raw=withContext(Dispatchers.IO){requireNotNull(projectText(storage,file))}
            require(raw.length<=64000){"Live CSS edit limit is 64K characters"}
            css=PreviewCssDraft(file,raw,raw)
            "The linked stylesheet will be served from your in-memory draft. If the page does not reference it, the preview will not change."
        }
        css?.let{draft->
            OutlinedTextField(draft.draft,{css=draft.copy(draft=it.take(64000))},label={Text("Live CSS draft")},enabled=idle,maxLines=10,modifier=Modifier.fillMaxWidth().testTag("advanced-preview-css-draft"))
            if(draft.before!=draft.draft){
                task("Save reviewed stylesheet"){
                    check(!dirty()&&!pending);check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
                    val edit=Revision(draft.path,draft.before,draft.draft)
                    require(cleaned(draft.draft)==draft.draft){"Recognized sensitive text is excluded"}
                    check(gate.review("Save live CSS changes?",edit.diff(),"Save CSS"))
                    checkpoint();applyBatch(listOf(edit),true)
                    css=draft.copy(before=draft.draft)
                    "Saved and verified stylesheet source."
                }
                TextButton({css=draft.copy(draft=draft.before)},enabled=idle){Text("Discard CSS draft")}
            }
        }
    }
}

@Composable
private fun Bench.advancedAndroidPanel(entry:String,device:PreviewDevice,dark:Boolean,locale:String,requestedRevision:Int){
    var model by remember{mutableStateOf<VisualNode?>(null)}
    var drawable by remember{mutableStateOf<Bitmap?>(null)}
    var strings by remember{mutableStateOf<Map<String,String>>(emptyMap())}
    var error by remember{mutableStateOf("Loading resource")}
    var revision by remember{mutableIntStateOf(0)}
    val scope=rememberCoroutineScope()
    DisposableEffect(run.storage){
        val listener=run.storage.addChangeListener{scope.launch{revision++}}
        onDispose{listener.close()}
    }
    LaunchedEffect(entry,device.density,locale,revision,requestedRevision){
        model=null;drawable=null;strings=emptyMap();error="Loading resource"
        delay(200)
        try{
            require(ChatTool.READ in run.enabled()){"Enable project read"}
            val source=withContext(Dispatchers.IO){requireNotNull(projectText(run.storage,androidPreviewPath(entry)))}
            if(entry.substringBeforeLast('/').substringAfterLast('/').startsWith("layout")){
                val paths=previewStringPaths(entry,locale)
                strings=withContext(Dispatchers.IO){
                    val base=projectText(run.storage,paths.first)?.let(::previewStrings).orEmpty()
                    val translated=paths.second?.let{projectText(run.storage,it)}?.let(::previewStrings).orEmpty()
                    base+translated
                }
                model=withContext(Dispatchers.Default){layoutModel(entry,source)}
            }else drawable=withContext(Dispatchers.Default){androidDrawablePreview(source,device.density)}
            error=""
        }catch(e:CancellationException){throw e}catch(e:Exception){error=cleaned(e.message.orEmpty()).take(180).ifBlank{"Resource preview unavailable"}}
    }
    XStudioCard("Android resource preview","Supported native layout and drawable resources",Icons.Outlined.Android){
        if(error.isNotBlank())Note(error)
        drawable?.let{bitmap->
            Image(bitmap.asImageBitmap(),"Rendered XML drawable",Modifier.fillMaxWidth().height(240.dp).background(if(dark)androidx.compose.ui.graphics.Color(0xff192125)else androidx.compose.ui.graphics.Color.White,RoundedCornerShape(12.dp)))
            Text("${bitmap.width} × ${bitmap.height} sampled pixels · ${device.density}× density")
        }
        model?.let{root->
            val colors=if(dark)darkColorScheme() else lightColorScheme()
            BoxWithConstraints(Modifier.fillMaxWidth().height(390.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),contentAlignment=Alignment.TopCenter){
                val scale=minOf(maxWidth.value/device.width,maxHeight.value/device.height,1f).coerceAtLeast(.1f)
                val density=LocalDensity.current
                Box(Modifier.size((device.width*scale).dp,(device.height*scale).dp).clip(RoundedCornerShape(10.dp))){
                    CompositionLocalProvider(LocalDensity provides Density(density.density*scale,1f)){
                        MaterialTheme(colorScheme=colors){
                            Surface(Modifier.fillMaxSize()){
                                Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)){
                                    root.children.forEach{node->advancedVisualElement(node,strings)}
                                }
                            }
                        }
                    }
                }
            }
            Text("${strings.size} resolved string names · "+locale.ifBlank{"base resources"})
        }
        Note("Supported XML layouts use a safe approximation of visible native controls, not project code or Android resource inflation. Drawable supports basic literal shape/vector paths; locale uses base/selected strings.xml and unresolved references remain visible.")
    }
}
@Composable
private fun advancedVisualElement(node:VisualNode,strings:Map<String,String>){
    val caption=localizedPreviewLabel(node.label.ifBlank{node.children.firstOrNull()?.label.orEmpty().ifBlank{node.tag}},strings)
    when{
        node.tag.endsWith("Button")->Button({},modifier=Modifier.padding(3.dp)){Text(caption)}
        node.tag in setOf("TextField","EditText","OutlinedTextField")->OutlinedTextField(caption,{},enabled=false)
        node.tag.equals("Switch",true)->Switch(false,null)
        node.tag.equals("Checkbox",true)->Checkbox(false,null)
        node.tag=="Spacer"->Spacer(Modifier.height(12.dp))
        node.tag.contains("Image")->OutlinedCard(Modifier.fillMaxWidth().height(80.dp)){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text("Image resource")}}
        node.children.isEmpty()->Text(caption,Modifier.padding(6.dp))
        node.horizontal->Row(Modifier.horizontalScroll(rememberScrollState()).padding(3.dp)){node.children.forEach{advancedVisualElement(it,strings)}}
        else->Column(Modifier.fillMaxWidth().border(1.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(6.dp)).padding(6.dp)){
            node.children.forEach{advancedVisualElement(it,strings)}
        }
    }
}
