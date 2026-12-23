package com.astracode.app

import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun LiveOfflineDocumentPreview(path:String,source:String,onClose:()->Unit){
    var html by remember(path){mutableStateOf<String?>(null)}
    var rows by remember(path){mutableStateOf<List<OfflineDocumentPreview.JsonRow>>(emptyList())}
    var message by remember(path){mutableStateOf("Preparing preview")}
    val kind=path.substringAfterLast('.').lowercase()
    LaunchedEffect(path,source){
        message="Refreshing local preview";html=null;rows=emptyList()
        delay(180)
        val result=withContext(Dispatchers.Default){
            runCatching{
                when(kind){
                    "json"->null to OfflineDocumentPreview.json(source)
                    "svg"->OfflineDocumentPreview.svg(source) to emptyList()
                    "md","markdown"->OfflineDocumentPreview.markdown(source) to emptyList()
                    else->OfflineDocumentPreview.html(source) to emptyList()
                }
            }
        }
        result.onSuccess{(page,tree)->html=page;rows=tree;message=""}
            .onFailure{message=it.message?:"Invalid or unsupported document"}
    }
    Surface(Modifier.fillMaxWidth().heightIn(min=130.dp,max=260.dp),color=MaterialTheme.colorScheme.surfaceContainerLow){
        Column{
            Row{
                Text("Live offline ${kind.uppercase()} preview",Modifier.weight(1f).padding(8.dp))
                TextButton(onClose){Text("Close preview")}
            }
            if(message.isNotBlank())Text(message,Modifier.padding(8.dp))
            if(rows.isNotEmpty())Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(8.dp)){
                rows.forEach{row->Text("  ".repeat(row.depth.coerceAtMost(12))+row.label+" · "+row.kind+" · "+row.value,style=MaterialTheme.typography.bodySmall)}
                if(rows.size==300)Text("Preview limited to first 300 nodes.")
            }
            val page=html
            if(page!=null)AndroidView(modifier=Modifier.fillMaxWidth().weight(1f).testTag("offline-document-render"),
                factory={ctx->WebView(ctx).apply{
                    settings.javaScriptEnabled=false
                    settings.javaScriptCanOpenWindowsAutomatically=false
                    settings.allowFileAccess=false;settings.allowContentAccess=false;settings.blockNetworkLoads=true
                    settings.setSupportMultipleWindows(false)
                    webViewClient=object:WebViewClient(){
                        override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
                        override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse =
                            WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),byteArrayOf().inputStream())
                    }
                }},
                onRelease={it.stopLoading();it.destroy()},
                update={view->
                    if(view.tag!=page){view.tag=page;view.loadDataWithBaseURL("https://offline-preview.invalid/",page,"text/html","UTF-8",null)}
                })
        }
    }
}
