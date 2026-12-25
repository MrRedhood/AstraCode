package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*

/** Reads only the selected saved source, off the UI thread. Previews never contact a model. */
@Composable
internal fun ChatProjectExcerptDialog(storage:FileManagementSystem,currentDraft:String,allowInsert:Boolean,
    close:()->Unit,scopeCurrent:()->Boolean={true},insert:(String)->Boolean){
    val scope=rememberCoroutineScope()
    var folder by remember(storage){mutableStateOf("")}
    var path by remember(storage){mutableStateOf("")}
    var listing by remember(storage){mutableStateOf<ExcerptFolder?>(null)}
    var loadingFolder by remember(storage){mutableStateOf(false)}
    var busy by remember(storage){mutableStateOf(false)}
    var source by remember(storage){mutableStateOf<ProjectExcerptSource?>(null)}
    var first by remember(storage){mutableStateOf("1")}
    var last by remember(storage){mutableStateOf("1")}
    var preview by remember(storage){mutableStateOf<ProjectExcerptPreview?>(null)}
    var query by remember(storage){mutableStateOf("")}
    var notice by remember(storage){mutableStateOf("")}
    var refresh by remember(storage){mutableIntStateOf(0)}
    val latestInsert by rememberUpdatedState(insert)
    val latestAllowed by rememberUpdatedState(allowInsert)
    val latestScope by rememberUpdatedState(scopeCurrent)
    LaunchedEffect(storage,folder,refresh){
        loadingFolder=true;listing=null
        try{
            if(latestScope()){
                val loaded=withContext(Dispatchers.IO){browseProjectExcerpts(storage,folder)}
                if(latestScope())listing=loaded
            }
        }
        catch(cancel:CancellationException){throw cancel}
        catch(_:Exception){notice="Could not open this project folder."}
        finally{loadingFolder=false}
    }
    fun openSource(target:String){
        if(busy||!latestScope())return
        busy=true;source=null;preview=null;notice=""
        scope.launch{
            try{
                if(!latestScope())return@launch
                val loaded=withContext(Dispatchers.IO){readProjectExcerpt(storage,target)}
                if(latestScope()){
                    source=loaded;path=loaded.path
                    first="1";last=minOf(40,loaded.lines).toString()
                }
            }catch(cancel:CancellationException){throw cancel}
            catch(error:Exception){
                notice=if(error is IllegalArgumentException) cleaned(error.message.orEmpty()).take(190).ifBlank{"Could not read source."}
                    else "Could not load saved UTF-8 source. Check that the path still exists."
            }finally{busy=false}
        }
    }
    fun insertPreview(item:ProjectExcerptPreview){
        if(busy||!latestAllowed||!latestScope())return
        busy=true;notice=""
        scope.launch{
            try{
                if(!latestScope())return@launch
                val valid=withContext(Dispatchers.IO){checkProjectExcerpt(storage,item)}
                if(!latestScope()){preview=null;source=null;notice="Project changed. Nothing was inserted."}
                else if(!valid){preview=null;source=null;notice="Saved source changed. Open the file again and review a new excerpt."}
                else if(!latestAllowed||!latestInsert(item.insertion))
                    notice="The current draft is not available or is too large. Nothing was inserted."
            }catch(cancel:CancellationException){throw cancel}
            catch(_:Exception){preview=null;source=null;notice="Saved source is no longer readable or permitted. Nothing was inserted."}
            finally{busy=false}
        }
    }
    // A stale caller cannot display already-cached source bytes either.
    if(!scopeCurrent())return
    StudioWindow("Project excerpt","Offline · saved source · explicit draft insertion",Icons.Outlined.Description,{if(!busy)close()}){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("chat-project-excerpt"),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(notice.isNotEmpty()) Text(notice,color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("chat-excerpt-notice"))
            if(busy||loadingFolder)LinearProgressIndicator(Modifier.fillMaxWidth())
            val current=source
            if(current==null){
                Text("Choose a saved text file. Only selected lines are inserted; unsaved editor buffers, signing keys and protected files are excluded.",
                    style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(path,{path=it.take(240)},Modifier.fillMaxWidth().testTag("chat-excerpt-path"),
                    label={Text("Relative saved file path")},singleLine=true,enabled=!busy)
                FilledTonalButton({openSource(path)},enabled=!busy&&projectExcerptPath(path),
                    modifier=Modifier.fillMaxWidth().testTag("chat-excerpt-open")){Text("Open saved source")}
                Row(Modifier.fillMaxWidth().glass(radius=16).padding(start=8.dp),verticalAlignment=Alignment.CenterVertically){
                    IconButton({folder=folder.substringBeforeLast('/',"");query="";notice=""},enabled=folder.isNotEmpty()&&!busy){Icon(Icons.Outlined.ArrowUpward,"Parent folder")}
                    Text(folder.ifEmpty{"Project root"},Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    IconButton({refresh++},enabled=!busy&&!loadingFolder){Icon(Icons.Outlined.Refresh,"Refresh project folder")}
                }
                OutlinedTextField(query,{query=it.take(120)},Modifier.fillMaxWidth(),singleLine=true,label={Text("Filter this folder")},enabled=!busy)
                val loaded=listing
                if(loaded?.capped==true) Text("Showing eligible entries from the first 300 directory entries. Type an exact relative path to open another file.",
                    style=MaterialTheme.typography.labelSmall)
                LazyColumn(Modifier.heightIn(max=360.dp).fillMaxWidth().testTag("chat-excerpt-directory"),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    items(loaded?.entries.orEmpty().filter{it.path.substringAfterLast('/').contains(query,true)},key={it.path}){entry->
                        OutlinedButton(onClick={
                            if(entry.folder){folder=entry.path;query="";notice=""}else openSource(entry.path)
                        },enabled=!busy,modifier=Modifier.fillMaxWidth()){
                            Icon(if(entry.folder)Icons.Outlined.Folder else Icons.Outlined.Description,null)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)){
                                Text(entry.path.substringAfterLast('/'),maxLines=1,overflow=TextOverflow.Ellipsis)
                                if(!entry.folder)Text("${entry.bytes} bytes",style=MaterialTheme.typography.labelSmall)
                            }
                            Icon(Icons.Outlined.ChevronRight,null)
                        }
                    }
                    if(loaded!=null&&loaded.entries.isEmpty())item{Text("No eligible saved source in this folder.")}
                }
            }else{
                TextButton({source=null;preview=null;notice=""},enabled=!busy){Icon(Icons.Outlined.ArrowBack,null);Spacer(Modifier.width(7.dp));Text("Choose another file")}
                Text(current.path,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text("${current.lines} saved lines · choose at most 200 lines and 8 KiB",
                    style=MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    OutlinedTextField(first,{first=it.filter(Char::isDigit).take(7);preview=null},Modifier.weight(1f).testTag("chat-excerpt-first"),
                        label={Text("First line")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true,enabled=!busy)
                    OutlinedTextField(last,{last=it.filter(Char::isDigit).take(7);preview=null},Modifier.weight(1f).testTag("chat-excerpt-last"),
                        label={Text("Last line")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true,enabled=!busy)
                }
                OutlinedButton({
                    if(!latestScope()){source=null;preview=null;notice="Project changed."}
                    else try{preview=previewProjectExcerpt(current,first.toIntOrNull()?:0,last.toIntOrNull()?:0);notice=""}
                    catch(error:IllegalArgumentException){preview=null;notice=error.message.orEmpty().ifBlank{"Invalid line range."}}
                },enabled=!busy,modifier=Modifier.fillMaxWidth().testTag("chat-excerpt-preview")){Text("Preview exact insertion")}
                val item=preview
                if(item!=null){
                    val appended=appendChatRecipe(currentDraft,item.insertion)
                    Text("${item.last-item.first+1} lines · ${item.bytes} source UTF-8 bytes · ${item.insertion.toByteArray(Charsets.UTF_8).size} bytes with label",
                        style=MaterialTheme.typography.labelMedium)
                    Text("Exact text appended to your editable draft",style=MaterialTheme.typography.labelLarge)
                    SelectionContainer(Modifier.heightIn(max=320.dp).fillMaxWidth().glass(radius=18).verticalScroll(rememberScrollState()).padding(12.dp)
                        .testTag("chat-excerpt-body")){
                        Text(item.insertion,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                    }
                    if(appended==null)Text("Shorten the existing draft before inserting.",color=MaterialTheme.colorScheme.error)
                    Button({insertPreview(item)},enabled=!busy&&allowInsert&&appended!=null,
                        modifier=Modifier.fillMaxWidth().testTag("chat-excerpt-insert")){Text("Recheck source & insert into draft")}
                }else{
                    Spacer(Modifier.height(4.dp))
                    Text("Review the range before insertion. The source is checked again before your draft changes. Nothing is sent until you explicitly send it.",
                        style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
