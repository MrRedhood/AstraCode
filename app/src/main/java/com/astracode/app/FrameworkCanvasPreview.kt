package com.astracode.app

import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

internal data class FrameworkCanvasBuild(val directory:File,val root:File,val framework:CanvasFramework)
internal fun canvasHarnessScript(kind:CanvasFramework,temp:File,project:File):String {
    val home=shellQuote(temp.absolutePath)
    return when(kind){
        CanvasFramework.REACT->"cd "+home+" && node "+shellQuote(File(temp,"build.cjs").absolutePath)+" "+shellQuote(project.absolutePath)
        CanvasFramework.FLUTTER->"cd "+home+" && flutter create --empty --platforms=web --no-pub astra_preview && cd astra_preview && cp ../astra_canvas_screen.dart lib/astra_canvas_screen.dart && cp ../preview_main.dart lib/main.dart && flutter pub get --offline && flutter build web --no-pub --no-web-resources-cdn"
        else->error("Use the native Compose canvas preview.")
    }
}
internal fun resolveCanvasPreviewFile(root:File,encodedPath:String):File?{
    if(encodedPath.length>1500 || '\\' in encodedPath || encodedPath.any(Char::isISOControl))return null
    val path=encodedPath.removePrefix("/").ifBlank{"index.html"}
    if(path.split('/').any{it.isBlank()||it=="."||it==".."})return null
    val candidate=File(root,path)
    return candidate.takeIf{it.canonicalFile==it.absoluteFile &&
        it.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()) && it.isFile && it.length() in 0..100L*1024*1024}
}
internal fun eraseCanvasPreviewAsync(dir:File){Thread({eraseCanvasPreview(dir)},"astra-preview-cleanup").apply{isDaemon=true;start()}}
internal fun eraseCanvasPreview(dir:File){
    runCatching{Files.walkFileTree(dir.toPath(),object:java.nio.file.SimpleFileVisitor<java.nio.file.Path>(){
        override fun visitFile(file:java.nio.file.Path,attrs:java.nio.file.attribute.BasicFileAttributes):java.nio.file.FileVisitResult{Files.deleteIfExists(file);return java.nio.file.FileVisitResult.CONTINUE}
        override fun postVisitDirectory(dir:java.nio.file.Path,error:IOException?):java.nio.file.FileVisitResult{if(error!=null)throw error;Files.deleteIfExists(dir);return java.nio.file.FileVisitResult.CONTINUE}
    })}
}
internal fun writeFrameworkCanvasHarness(kind:CanvasFramework,source:String,tmp:File,project:File):File {
    require(kind!=CanvasFramework.COMPOSE && parseCanvas(kind,source)!=null)
    require(tmp.isDirectory && tmp.list().orEmpty().isEmpty())
    return if(kind==CanvasFramework.REACT){
                require(File(project,"node_modules/esbuild").isDirectory && File(project,"node_modules/react").isDirectory && File(project,"node_modules/react-dom").isDirectory){"Install compatible React, react-dom and esbuild in this project first."}
                File(tmp,"Canvas.jsx").writeText(source)
                File(tmp,"entry.jsx").writeText("""import React from 'react';
import {createRoot} from 'react-dom/client';
import Canvas from './Canvas.jsx';
createRoot(document.getElementById('app')).render(<Canvas onAction={id => document.getElementById('status').textContent='Preview action '+id}/>);""")
                File(tmp,"index.html").writeText("""<!doctype html><html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><div id="app"></div><p id="status" aria-live="polite"></p><script src="bundle.js"></script></html>""")
                File(tmp,"build.cjs").writeText("""const path=require('path');
const project=process.argv[2];
const modules=path.join(project,'node_modules');
require(path.join(modules,'esbuild')).build({absWorkingDir:__dirname,entryPoints:['entry.jsx'],bundle:true,platform:'browser',nodePaths:[modules],outfile:'bundle.js'}).catch(e=>{console.error(e);process.exitCode=1});""")
                tmp
            }else{
                File(tmp,"astra_canvas_screen.dart").writeText(source)
                File(tmp,"preview_main.dart").writeText("""import 'package:flutter/material.dart';
import 'astra_canvas_screen.dart';
void main() => runApp(MaterialApp(home: Scaffold(body: SafeArea(child: AstraCanvasScreen()))));""")
                File(tmp,"astra_preview/build/web")
            }
}
internal suspend fun DevelopmentRun.buildFrameworkCanvas(kind:CanvasFramework,source:String):FrameworkCanvasBuild{
    require(kind!=CanvasFramework.COMPOSE && parseCanvas(kind,source)!=null)
    require(ChatTool.TERMINAL in enabled() && ChatTool.READ in enabled())
    val project=projectRoot()
    val sourceHash=withContext(Dispatchers.Default){cacheDigest(source.byteInputStream())}
    check(gate.review("Build real "+kind.name+" preview?","Build only the exact generated component in a temporary isolated preview directory. Source SHA "+sourceHash+
        "\nUses your installed trusted toolchain and dependencies, no project source overwritten or packages installed automatically. Flutter requires compatible SDK and offline package cache; toolchain may attempt network access. React requires project-installed React, React DOM and esbuild. Build scripts are not an OS sandbox.","Build preview"))
    val tmp=withContext(Dispatchers.IO){require(app.cacheDir.usableSpace>(if(kind==CanvasFramework.FLUTTER)512L*1024*1024 else 128L*1024*1024)){"Not enough free preview build storage."};Files.createTempDirectory(app.cacheDir.toPath(),"astra-framework-preview-").toFile().canonicalFile}
    var success=false
    try{
        val output=withContext(Dispatchers.IO){writeFrameworkCanvasHarness(kind,source,tmp,project)}
        val result=command(canvasHarnessScript(kind,tmp,project),privateOutput=true)
        check(result.ok){"Framework build did not succeed. Check installed runtime and cached dependencies. No verified preview available."}
        withContext(Dispatchers.IO){
            require(output.canonicalFile==output.absoluteFile && output.canonicalFile.toPath().startsWith(tmp.toPath()))
            require(resolveCanvasPreviewFile(output,"/index.html")!=null)
            var total=0L;var count=0
            Files.walkFileTree(output.toPath(),object:java.nio.file.SimpleFileVisitor<java.nio.file.Path>(){
                override fun visitFile(file:java.nio.file.Path,attrs:java.nio.file.attribute.BasicFileAttributes):java.nio.file.FileVisitResult{
                    require(attrs.isRegularFile && ++count<=10000);total+=attrs.size();require(total<=256L*1024*1024){"Preview output exceeds storage limit."};return java.nio.file.FileVisitResult.CONTINUE
                }
            })
            if(kind==CanvasFramework.REACT)require(resolveCanvasPreviewFile(output,"/bundle.js")!=null)
            else require(resolveCanvasPreviewFile(output,"/main.dart.js")!=null)
        }
        success=true
        return FrameworkCanvasBuild(tmp,output,kind)
    }finally{if(!success)withContext(kotlinx.coroutines.NonCancellable+Dispatchers.IO){eraseCanvasPreview(tmp)}}
}
private fun canvasPreviewHost(build:FrameworkCanvasBuild)="astra-"+build.directory.name.substringAfterLast('-')+".invalid"
private fun deniedPreviewResponse()=WebResourceResponse("text/plain","UTF-8",403,"Denied",emptyMap(),ByteArrayInputStream(byteArrayOf()))
private fun previewMime(file:File)=when(file.extension.lowercase()){
    "html"->"text/html";"js","mjs"->"application/javascript";"css"->"text/css";"json"->"application/json";"wasm"->"application/wasm"
    "svg"->"image/svg+xml";"png"->"image/png";"jpg","jpeg"->"image/jpeg";"webp"->"image/webp";"woff"->"font/woff";"woff2"->"font/woff2";"ttf"->"font/ttf"
    else->"application/octet-stream"
}
@Composable
internal fun FrameworkCanvasView(build:FrameworkCanvasBuild,onCreated:(WebView)->Unit={}){
    var viewport by remember(build){mutableStateOf(ResponsiveViewport.Phone)}
    var failure by remember(build){mutableStateOf(false)}
    val webView=remember(build){arrayOfNulls<WebView>(1)}
    val host=remember(build){canvasPreviewHost(build)}
    var browserZoom by remember(build){mutableIntStateOf(100)}
    DisposableEffect(build){onDispose{webView[0]?.destroy()}}
    Note("Actual compiled "+build.framework.name+" preview. Local static files only; network and external navigation denied. Choose logical browser viewport; no native OS or hinge simulation.")
    Row(Modifier.horizontalScroll(rememberScrollState())){
        ResponsiveViewport.entries.forEach{p->FilterChip(viewport==p,{viewport=p},{Text(p.title)})}
    }
    Row(Modifier.horizontalScroll(rememberScrollState())){listOf(100,130,200).forEach{zoom->FilterChip(browserZoom==zoom,{browserZoom=zoom},{Text("Browser text "+zoom+"%")})}}
    if(failure)Note("The framework preview reported an error. Build success does not prove rendering success.")
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val scale=viewportScale(maxWidth.value,viewport)
        // Preserve the actual native browser viewport, then scale the rendered surface to fit.
        Layout(content={AndroidView(factory={context->
            WebView(context).apply{
                webView[0]=this
                settings.javaScriptEnabled=true
                settings.domStorageEnabled=false
                settings.allowFileAccess=false;settings.allowContentAccess=false
                settings.javaScriptCanOpenWindowsAutomatically=false
                settings.setGeolocationEnabled(false)
                settings.setSupportMultipleWindows(false)
                settings.mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.cacheMode=android.webkit.WebSettings.LOAD_NO_CACHE
                webViewClient=object:WebViewClient(){
                    override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=request.url.host!=host || request.url.scheme!="https"
                    override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse{
                        val uri=request.url
                        if(uri.scheme!="https" || uri.host!=host || request.method!="GET")return deniedPreviewResponse()
                        val file=runCatching{resolveCanvasPreviewFile(build.root,uri.path.orEmpty())}.getOrNull()?:return deniedPreviewResponse()
                        return runCatching{WebResourceResponse(previewMime(file),if(previewMime(file).startsWith("text/")||file.extension in setOf("js","json"))"UTF-8" else null,200,"OK",mapOf("Content-Security-Policy" to "default-src 'self' data: blob:; connect-src 'self'; script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval' blob:; style-src 'self' 'unsafe-inline'; frame-src 'none'; object-src 'none'; form-action 'none'"),file.inputStream())}.getOrElse{deniedPreviewResponse()}
                    }
                    override fun onReceivedError(view:WebView,request:WebResourceRequest,error:android.webkit.WebResourceError){if(request.isForMainFrame)failure=true}
                }
                loadUrl("https://"+host+"/index.html");onCreated(this)
            }
        },update={view->view.settings.textZoom=browserZoom})}){measurables,constraints->
            val width=viewport.width.dp.roundToPx();val height=viewport.height.dp.roundToPx()
            val child=measurables.single().measure(Constraints.fixed(width,height))
            layout((width*scale).toInt().coerceIn(constraints.minWidth,constraints.maxWidth),(height*scale).toInt().coerceIn(constraints.minHeight,constraints.maxHeight)){
                child.placeWithLayer(0,0){scaleX=scale;scaleY=scale;transformOrigin=TransformOrigin(0f,0f)}
            }
        }
    }
}
