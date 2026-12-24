package com.astracode.app

import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

@Composable
internal fun LocalDocumentationHub(records:ProjectRecords,initialId:String?=null,allowOnline:Boolean=true){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var docs by remember(records){mutableStateOf(emptyList<LocalDocumentation>())}
    var ready by remember(records){mutableStateOf(false)}
    var job by remember(records){mutableStateOf<Job?>(null)}
    var selected by remember(records,initialId){mutableStateOf(initialId)}
    var title by remember{mutableStateOf("")}
    var url by remember{mutableStateOf("")}
    var importTitle by remember{mutableStateOf("")}
    var query by remember{mutableStateOf("")}
    var page by remember(selected){mutableIntStateOf(0)}
    var message by remember{mutableStateOf("")}
    var review by remember{mutableStateOf<Pair<String,String>?>(null)}
    suspend fun add(doc:LocalDocumentation){
        val next=(listOf(doc)+docs.filterNot{it.id==doc.id}).take(12)
        withContext(Dispatchers.IO){storeLocalDocumentation(records,next)}
        docs=next;selected=doc.id;message="Saved protected local document"
    }
    LaunchedEffect(records){
        try{docs=withContext(Dispatchers.IO){readLocalDocumentation(records)};ready=true}
        catch(e:CancellationException){throw e}catch(e:Exception){message="Protected documentation could not be loaded"}
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&ready&&job==null)job=scope.launch{
            try{
                val text=withContext(Dispatchers.IO){
                    val ctx=currentCoroutineContext()
                    val content=requireNotNull(context.contentResolver.openInputStream(uri)).use{readBoundedDocumentation(it){ctx.ensureActive()}}
                    inertDocumentationText(content,context.contentResolver.getType(uri)?.contains("html",true)==true)
                }
                add(newLocalDocumentation(importTitle,"Local import",text))
            }catch(e:CancellationException){throw e}catch(e:Exception){message=cleaned(e.message.orEmpty()).take(150)}
            finally{job=null}
        }
    }
    SectionHeading("Local documentation hub")
    Note("Store and search up to twelve encrypted local documentation copies. Imports need no connection; official HTTPS download is optional and reviewed, with no credentials, redirects, scripts or additional assets. Pages become inert readable text; no model/API used.")
    OutlinedTextField(title,{title=it.take(120)},label={Text("Document title")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=ready&&job==null)
    Row{
        Button({importTitle=title.trim();picker.launch(arrayOf("text/*","application/xhtml+xml"))},enabled=ready&&job==null&&title.isNotBlank()){Text("Import local docs")}
        if(job!=null)TextButton({job?.cancel()}){Text("Stop")}
    }
    OutlinedTextField(url,{url=it.take(500)},label={Text("Official HTTPS documentation URL")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=ready&&job==null&&allowOnline)
    Button({review=title.trim() to url.trim()},enabled=ready&&job==null&&allowOnline&&title.isNotBlank()&&documentationUrl(url.trim())!=null){Text("Review download")}
    if(!allowOnline)Note("External requests disabled in Offline mode. Local imports remain available.")
    review?.let{(name,exact)->
        AlertDialog(onDismissRequest={review=null},title={Text("Download one document?")},text={
            Note(exact+"\n\nFetches at most 512 KiB once from this official host. No external assets, redirects, account, AI or automatic refresh. Stored privately for later offline reading.")
        },confirmButton={TextButton({
            review=null
            if(allowOnline&&job==null)job=scope.launch{
                try{
                    val content=withContext(Dispatchers.IO){val ctx=currentCoroutineContext();downloadLocalDocumentation(exact){ctx.ensureActive()}}
                    add(newLocalDocumentation(name,exact,content))
                }catch(e:CancellationException){throw e}catch(e:Exception){message=cleaned(e.message.orEmpty()).take(150)}
                finally{job=null}
            }
        },enabled=allowOnline){Text("Download exact page")}},dismissButton={TextButton({review=null}){Text("Cancel")}})
    }
    if(message.isNotBlank())Note(message)
    OutlinedTextField(query,{query=it.take(120)},label={Text("Search local documentation")},singleLine=true,modifier=Modifier.fillMaxWidth())
    docs.filter{it.title.contains(query,true)||it.text.contains(query,true)}.forEach{doc->
        TextButton({selected=doc.id;page=if(query.isBlank())0 else doc.text.indexOf(query,ignoreCase=true).coerceAtLeast(0)/12000}){Text(doc.title)}
    }
    docs.firstOrNull{it.id==selected}?.let{doc->
        Note(doc.source+" · historical local copy")
        val pages=(doc.text.length+11999)/12000
        val current=page.coerceIn(0,pages-1)
        Row{
            TextButton({page=current-1},enabled=current>0){Text("Previous")}
            Note((current+1).toString()+"/"+pages)
            TextButton({page=current+1},enabled=current+1<pages){Text("Next")}
            TextButton({
                if(job==null)job=scope.launch{
                    try{
                        val next=docs.filterNot{it.id==doc.id}
                        withContext(Dispatchers.IO){storeLocalDocumentation(records,next)}
                        docs=next;selected=null;message="Removed local document"
                    }catch(e:CancellationException){throw e}catch(e:Exception){message="Could not remove local document"}
                    finally{job=null}
                }
            },enabled=job==null){Text("Remove")}
        }
        SelectionContainer{Text(doc.text.substring(current*12000,minOf(doc.text.length,(current+1)*12000)),style=MaterialTheme.typography.bodySmall)}
    }
}
@Composable
internal fun AdvancedLocalClipboard(records:ProjectRecords){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    val manager=remember(context){context.getSystemService(ClipboardManager::class.java)}
    var data by remember(records){mutableStateOf(LocalClipState(false,emptyList()))}
    var ready by remember(records){mutableStateOf(false)}
    var job by remember(records){mutableStateOf<Job?>(null)}
    var label by remember{mutableStateOf("")}
    var snippet by remember{mutableStateOf("")}
    var filter by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("")}
    var disable by remember{mutableStateOf(false)}
    fun update(next:LocalClipState){
        if(job!=null)return
        job=scope.launch{
            try{withContext(Dispatchers.IO){saveLocalClips(records,next)};data=next;status="Protected local data updated"}
            catch(e:CancellationException){throw e}catch(e:Exception){status="Could not save protected local data"}
            finally{job=null}
        }
    }
    LaunchedEffect(records){
        try{data=withContext(Dispatchers.IO){loadLocalClips(records)};ready=true}
        catch(e:CancellationException){throw e}catch(e:Exception){status="Protected clipboard state unavailable"}
    }
    SectionHeading("Advanced clipboard and snippets")
    Note("Opt in to encrypted per-workspace snippets and local clipboard history. Capture only when you explicitly tap in the foreground. Android-sensitive clips, likely credentials, URI/file/image data and oversized text are rejected. Unknown secrets may not be detected; never capture them. Nothing is sent to an AI or executed.")
    Row{
        Checkbox(data.enabled,{if(it)update(LocalClipState(true,emptyList())) else disable=true},enabled=ready&&job==null)
        Text("Enable protected local clipboard")
    }
    if(disable)AlertDialog(onDismissRequest={disable=false},title={Text("Disable and erase local clipboard history and snippets?")},text={Note("Removes the encrypted local records; does not change Android's current clipboard.")},
        confirmButton={TextButton({disable=false;update(LocalClipState(false,emptyList()))}){Text("Erase and disable")}},
        dismissButton={TextButton({disable=false}){Text("Cancel")}})
    if(status.isNotBlank())Note(status)
    if(!data.enabled)return
    Button({
        try{
            val text=manager?.let(::currentClipboardText)
            if(text==null)status="Clipboard is unavailable, sensitive, non-text or too large."
            else update(addLocalClip(data,"Clipboard",text,false))
        }catch(e:Exception){status="Clipboard is unavailable while not focused."}
    },enabled=job==null){Text("Capture current text clipboard")}
    OutlinedTextField(label,{label=it.take(80)},label={Text("Snippet name")},singleLine=true,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(snippet,{snippet=it.take(16000)},label={Text("Snippet text")},minLines=3,maxLines=6,modifier=Modifier.fillMaxWidth())
    Button({
        try{update(addLocalClip(data,label,snippet,true));label="";snippet=""}catch(e:Exception){status=e.message.orEmpty()}
    },enabled=job==null&&label.isNotBlank()&&snippet.isNotBlank()){Text("Save protected snippet")}
    OutlinedTextField(filter,{filter=it.take(100)},label={Text("Search local clipboard")} ,singleLine=true,modifier=Modifier.fillMaxWidth())
    data.items.filter{it.label.contains(filter,true)||it.text.contains(filter,true)}.forEach{clip->
        Text(clip.label+" · "+if(clip.snippet)"Snippet" else "History",style=MaterialTheme.typography.labelLarge)
        SelectionContainer{Note(clip.text.take(600))}
        Row{
            TextButton({
                try{manager?.let{copyProtectedSnippet(it,clip.text)};status="Copied text; paste manually into destination"}
                catch(e:Exception){status="Could not copy snippet"}
            },enabled=manager!=null){Text("Copy")}
            TextButton({update(data.copy(items=data.items.filterNot{it.id==clip.id}))},enabled=job==null){Text("Remove")}
        }
    }
}
