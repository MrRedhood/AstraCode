package com.astracode.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.connectors.AiConversationStore
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*
import java.io.ByteArrayInputStream

@Composable
internal fun AstraExperienceHub(storage:WorkspaceStorage,workspace:String,chats:AiConversationStore,records:ProjectRecords,
    actualActivity:List<GlobalLocalActivity>,allowOnline:Boolean,onLink:(AstraLink)->Unit,onClose:()->Unit,
    initialPage:String="Search"){
    var page by remember(initialPage){mutableStateOf(initialPage)}
    var query by remember{mutableStateOf("")}
    var result by remember(workspace){mutableStateOf<UniversalSearchResult?>(null)}
    var task by remember(workspace){mutableStateOf<Job?>(null)}
    var status by remember{mutableStateOf("")}
    var initialDoc by remember{mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope()
    val agents by liveAgentRegistry.state.collectAsState()
    val context=LocalContext.current
    var scheduledJobs by remember{mutableStateOf<List<String>>(emptyList())}
    LaunchedEffect(page){if(page=="Activity")while(true){
        scheduledJobs=withContext(Dispatchers.IO){runCatching{context.getSystemService(android.app.job.JobScheduler::class.java)?.allPendingJobs.orEmpty().mapNotNull{job->when(job.service.className.substringAfterLast('.')){"VaultBackupJob"->"Encrypted snapshot";"ScheduledAuditJob"->"Local quality audit";else->null}}}.getOrDefault(emptyList())}
        delay(2000)
    }}
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Text("Astra experience",style=MaterialTheme.typography.titleLarge)
                    TextButton(onClose){Text("Close")}
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())){
                    listOf("Search","Activity","Documentation","Clipboard").forEach{tab->
                        FilterChip(page==tab,{page=tab},{Text(tab)},modifier=Modifier.testTag("astra-hub-"+tab.lowercase()))
                    }
                }
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())){
                    when(page){
                        "Search"->{
                            SectionHeading("Universal local search")
                            Note("Current workspace only: names, bounded saved code, supported command drafts, settings categories, retained chats and offline documents. Search terms and results never leave the app.")
                            OutlinedTextField(query,{query=it.take(120);result=null},label={Text("Search everything")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=task==null)
                            Row{
                                Button({
                                    val exact=query
                                    task=scope.launch{
                                        try{result=withContext(Dispatchers.IO){localUniversalSearch(storage,workspace,chats,records,exact)}}
                                        catch(e:CancellationException){throw e}
                                        catch(e:Exception){status=cleaned(e.message.orEmpty()).take(150)}
                                        finally{task=null}
                                    }
                                },enabled=query.trim().length>=2&&task==null){Text("Search local workspace")}
                                if(task!=null)TextButton({task?.cancel()}){Text("Stop")}
                            }
                            if(status.isNotBlank())Note(status)
                            result?.let{found->
                                Note(found.hits.size.toString()+" matches · "+found.note)
                                found.hits.groupBy{it.category}.forEach{(category,items)->
                                    SectionHeading(category)
                                    items.forEach{hit->
                                        TextButton({
                                            if(astraValidLink(hit.link)){
                                                if(hit.link is AstraLink.Documentation){initialDoc=hit.link.id;page="Documentation"}
                                                else onLink(hit.link)
                                            }
                                        }){Text(hit.title)}
                                        if(hit.detail.isNotBlank())Note(hit.detail)
                                    }
                                }
                            }
                        }
                        "Activity"->{
                            SectionHeading("Global active work")
                            Note("Shows actual app-managed running/awaiting actions. Does not claim external processes, provider tasks or OS background work are visible.")
                            if(actualActivity.isEmpty()&&agents.activities.isEmpty()&&scheduledJobs.isEmpty())Note("No tracked active work.")
                            actualActivity.forEach{row->
                                TextButton({if(astraValidLink(row.target))onLink(row.target)}){Text(row.label+" · "+row.state)}
                            }
                            agents.activities.forEach{activity->
                                val same=activity.workspaceId==liveWorkspaceId(workspace)
                                TextButton({if(same)onLink(AstraLink.AgentTimeline(activity.workspaceId))else onLink(AstraLink.WorkspaceManager)}){
                                    Text(activity.projectLabel+" · "+activity.lane)
                                }
                                activity.rows.forEach{row->Note(row.label+" · "+row.status)}
                                if(!same)Note("Other workspace · open its workspace to inspect local history")
                            }
                            if(scheduledJobs.isNotEmpty())SectionHeading("Android scheduled work (not necessarily running)")
                            scheduledJobs.forEach{label->Note(label+" · scheduled subject to OS constraints")}
                            if(agents.overflow)Note("More agent activity than can be displayed.")
                        }
                        "Documentation"->LocalDocumentationHub(records,initialDoc,allowOnline)
                        "Clipboard"->AdvancedLocalClipboard(records)
                    }
                }
            }
        }
    }
}

/** Dedicated built-in preview for exact loopback endpoints. Not an arbitrary public browser. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun AstraLocalEndpointPreview(url:String,onClose:()->Unit){
    val origin=requireNotNull(astraLocalEndpoint(url))
    if(com.astracode.connectors.AstraOfflineNetwork.enabled){OfflineLocalTextPreview(origin,onClose);return}
    val context=LocalContext.current
    var scripts by remember(url){mutableStateOf(false)}
    var review by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var rendererLost by remember(origin){mutableStateOf(false)}
    var reloadEpoch by remember(origin){mutableIntStateOf(0)}
    var lease by remember(origin){mutableStateOf<java.io.Closeable?>(null)}
    var leaseChecked by remember(origin){mutableStateOf(false)}
    DisposableEffect(origin){
        val granted=runCatching{com.astracode.connectors.AstraOfflineNetwork.beginExternal()}.getOrNull()
        lease=granted;leaseChecked=true
        onDispose{granted?.close()}
    }
    if(!leaseChecked){Dialog(onDismissRequest=onClose){Surface{Text("Preparing local browser",Modifier.padding(24.dp))}};return}
    if(lease==null){OfflineLocalTextPreview(origin,onClose);return}
    val view=remember(origin,scripts,reloadEpoch){
        WebView(context).apply{
            settings.javaScriptEnabled=scripts
            settings.domStorageEnabled=scripts
            settings.allowFileAccess=false;settings.allowContentAccess=false
            settings.mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically=false
            settings.setSupportMultipleWindows(false)
            webViewClient=object:WebViewClient(){
                override fun shouldInterceptRequest(v:WebView,request:WebResourceRequest):WebResourceResponse? =
                    if(sameAstraLocalEndpoint(origin,request.url.toString()))null
                    else WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),ByteArrayInputStream("External request blocked".toByteArray()))
                override fun shouldOverrideUrlLoading(v:WebView,request:WebResourceRequest):Boolean=
                    !sameAstraLocalEndpoint(origin,request.url.toString())
                override fun onPageStarted(v:WebView,address:String,icon:Bitmap?){
                    if(address!="about:blank"&&!sameAstraLocalEndpoint(origin,address)){v.stopLoading();error="Navigation outside selected local origin blocked."}
                }
                override fun onReceivedError(v:WebView,request:WebResourceRequest,e:android.webkit.WebResourceError){
                    if(request.isForMainFrame)error=e.description.toString().take(140)
                }
                override fun onRenderProcessGone(v:WebView,detail:android.webkit.RenderProcessGoneDetail):Boolean{
                    rendererLost=true
                    error="Local browser renderer stopped. Reload explicitly; trusted scripts will stay disabled."
                    return true
                }
            }
            loadUrl(origin.toASCIIString())
        }
    }
    val released=remember(view){java.util.concurrent.atomic.AtomicBoolean(false)}
    fun releaseView(v:WebView){
        if(released.compareAndSet(false,true)){
            if(!rendererLost)runCatching{v.stopLoading()}
            runCatching{(v.parent as? android.view.ViewGroup)?.removeView(v)}
            runCatching{v.destroy()}
        }
    }
    DisposableEffect(view){onDispose{releaseView(view)}}
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)){
                Row{Text("Local development browser",Modifier.weight(1f));TextButton(onClose){Text("Close")}}
                Note(origin.toASCIIString())
                Note("Loopback only. Ordinary requests outside this origin are blocked. Scripts are disabled by default: only enable for trusted local development pages; script/network isolation is not a general sandbox.")
                Row{
                    TextButton({
                        if(rendererLost){scripts=false;error="";reloadEpoch++;rendererLost=false}
                        else view.reload()
                    }){Text("Reload")}
                    TextButton({if(scripts)scripts=false else review=true},enabled=!rendererLost){Text(if(scripts)"Disable scripts" else "Review enable scripts")}
                }
                if(error.isNotBlank())Note(error)
                if(!rendererLost)AndroidView(factory={view},onRelease={releaseView(it)},modifier=Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
    if(review)AlertDialog(onDismissRequest={review=false},title={Text("Enable scripts for this local page?")},text={
        Note("Only for trusted project code. JavaScript can access local service data and may make requests through browser mechanisms. Disconnect for strict offline testing. This does not grant file, content or native tool access.")
    },confirmButton={TextButton({if(lease!=null)scripts=true;review=false}){Text("Enable")}},dismissButton={TextButton({review=false}){Text("Cancel")}})
}

@Composable private fun OfflineLocalTextPreview(origin:java.net.URI,onClose:()->Unit){
    var reload by remember(origin){mutableIntStateOf(0)}
    var text by remember(origin){mutableStateOf("Loading local endpoint")}
    LaunchedEffect(origin,reload){
        text=withContext(Dispatchers.IO){
            runCatching{
                val c=origin.toURL().openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection
                try{
                    c.instanceFollowRedirects=false;c.connectTimeout=5000;c.readTimeout=5000
                    require(c.responseCode in 200..299){"Local endpoint HTTP "+c.responseCode}
                    val raw=c.inputStream.use{readBoundedDocumentation(it)}
                    inertDocumentationText(raw,c.contentType?.contains("html",true)==true)
                }finally{c.disconnect()}
            }.getOrElse{it.message?:"Local endpoint unavailable"}
        }
    }
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp)){
                Row{Text("Offline local endpoint",Modifier.weight(1f));TextButton({reload++}){Text("Reload")};TextButton(onClose){Text("Close")}}
                Note("Static local text preview: no scripts, subresources or redirects.")
                Note(origin.toASCIIString())
                Text(text,Modifier.weight(1f).verticalScroll(rememberScrollState()))
            }
        }
    }
}
