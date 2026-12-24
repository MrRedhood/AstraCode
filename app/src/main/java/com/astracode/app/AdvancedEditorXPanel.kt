package com.astracode.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import com.astracode.connectors.ActivityKind
import kotlin.math.min

@Composable
internal fun XStudioCard(title:String,detail:String,icon:ImageVector,content:@Composable ColumnScope.()->Unit){
    Surface(modifier=Modifier.fillMaxWidth().padding(vertical=5.dp),shape=RoundedCornerShape(18.dp),
        color=MaterialTheme.colorScheme.surfaceContainerLow,tonalElevation=1.dp){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.secondaryContainer){
                    Icon(icon,null,Modifier.padding(10.dp).size(24.dp),tint=MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Column(Modifier.weight(1f)){
                    Text(title,style=MaterialTheme.typography.titleMedium)
                    Text(detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}
@Composable
private fun XField(value:String,set:(String)->Unit,label:String,enabled:Boolean=true,maxLines:Int=1,tag:String="",limit:Int=300){
    OutlinedTextField(value,{set(it.take(limit))},label={Text(label)},enabled=enabled,
        singleLine=maxLines==1,maxLines=maxLines,modifier=Modifier.fillMaxWidth().then(if(tag.isBlank())Modifier else Modifier.testTag(tag)))
}
@Composable
private fun XCode(body:String,limit:Int=4000){
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
        SelectionContainer{Text(body.take(limit),Modifier.padding(10.dp),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
    }
}
private data class XByteSnapshot(val path:String,val bytes:ByteArray)
private data class XTextSnapshot(val path:String,val text:String)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Bench.advancedEditorXPanel(privateProject:Boolean){
    var tab by remember(run.workspace){mutableStateOf("Hex")}
    Note("Inspect, compare and edit locally. Byte operations work on explicitly selected private files up to 512 KiB. Text changes use exact-base review and the existing source journal.")
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
        listOf("Hex","Binary diff","Unicode","Encoding","Regex","JSON tree","YAML/TOML","Structure diff","Cross-file undo","Conflicts").forEach{mode->
            FilterChip(tab==mode,{tab=mode},{Text(mode)},enabled=idle,
                modifier=Modifier.testTag("editor-x-tab-"+mode.lowercase().replace(' ','-').replace('/','-')))
        }
    }
    if(!privateProject){Note("Select a private project for local source and byte tools.");return}
    key(run.workspace,tab){
        when(tab){
            "Hex","Binary diff","Encoding"->editorXBytePanel(tab)
            "Unicode","Regex","YAML/TOML"->editorXAnalysisPanel(tab)
            "JSON tree"->editorXJsonPanel()
            "Structure diff"->editorXStructurePanel()
            "Cross-file undo"->editorXUndoPanel()
            "Conflicts"->editorXConflictPanel()
        }
    }
}
@Composable
private fun Bench.editorXBytePanel(mode:String){
    val encoding=mode=="Encoding"
    var path by remember{mutableStateOf("")}
    var other by remember{mutableStateOf("")}
    var snapshot by remember{mutableStateOf<XByteSnapshot?>(null)}
    var offset by remember{mutableIntStateOf(0)}
    var offsetInput by remember{mutableStateOf("0")}
    var patch by remember{mutableStateOf("")}
    var from by remember{mutableStateOf("UTF-8")}
    var to by remember{mutableStateOf("UTF-16LE")}
    var proposal by remember{mutableStateOf<EditorXByteEdit?>(null)}
    var difference by remember{mutableStateOf<EditorX.BinaryComparison?>(null)}
    var decoded by remember{mutableStateOf("")}
    var record by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var journalReady by remember(run.workspace){mutableStateOf(false)}
    var journalError by remember(run.workspace){mutableStateOf("")}
    var journalRefresh by remember{mutableIntStateOf(0)}
    LaunchedEffect(run.workspace,journalRefresh,run.active){
        try{record=withContext(Dispatchers.IO){run.records.read(editorXByteJournal)};journalReady=true;journalError=""}
        catch(e:CancellationException){throw e}catch(e:Exception){journalError="Byte recovery unavailable";journalReady=false}
    }
    XStudioCard(mode,when(mode){"Hex"->"Offset, exact bytes and ASCII";"Encoding"->"Strict, reversible character conversion";else->"Exact positional differences"},Icons.Outlined.Code){
        if(journalError.isNotBlank())Note(journalError)
        if(record.isNotEmpty()){
            Note("An interrupted byte transaction is recorded. Restore its exact original bytes before starting another write. Any foreign change blocks restoration.")
            task("Review byte recovery",journalReady){
                check(!dirty()&&!pending)
                check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
                val saved=record;val edit=requireNotNull(EditorXByteEdit.read(saved))
                authorize(ChatTool.WRITE,"Restore original bytes of "+edit.path)
                check(gate.review("Restore interrupted byte edit?",edit.path+"\nOriginal SHA-256 "+contentId(edit.before),"Restore original"))
                withGuardedLocalMutation{
                    withContext(NonCancellable+Dispatchers.IO){
                        check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
                        recoverEditorXBytes(storage,records,saved,ProjectAiRuleMemory(app,workspace))
                    }
                }
                refresh(mapOf(edit.path to ActivityKind.EDITED));journalRefresh++;snapshot=null;proposal=null
                "Recovered and verified original bytes."
            }
        }
        XField(path,{path=it;snapshot=null;proposal=null;difference=null;decoded=""},"Private file path",idle,tag="editor-x-byte-path")
        if(mode=="Binary diff")XField(other,{other=it;difference=null},"Compare file path",idle)
        task(if(mode=="Binary diff")"Compare binary files" else "Load exact bytes",path.isNotBlank()&&(mode!="Binary diff"||other.isNotBlank())){
            val first=EditorX.bytePath(path.trim(),encoding)
            authorize(ChatTool.READ,"Inspect local bytes of "+first)
            val bytes=withContext(Dispatchers.IO){EditorX.readBytes(storage,first,encoding)}
            snapshot=XByteSnapshot(first,bytes);offset=0;offsetInput="0";proposal=null;decoded=""
            if(mode=="Binary diff"){
                val next=EditorX.bytePath(other.trim())
                authorize(ChatTool.READ,"Compare local bytes of "+next)
                val right=withContext(Dispatchers.IO){EditorX.readBytes(storage,next)}
                difference=withContext(Dispatchers.Default){EditorX.compare(bytes,right)}
            }
            "Read ${bytes.size} bytes · SHA-256 "+contentId(bytes)
        }
        if(mode=="Binary diff"){
            difference?.let{comparison->
                Text("${comparison.count} different byte positions",style=MaterialTheme.typography.titleMedium)
                if(comparison.count==0)Note("Exact byte equality")
                comparison.firstDifferences.take(64).forEach{row->
                    Row(Modifier.fillMaxWidth().border(1.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(6.dp)).padding(7.dp),
                        horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                        Text("%08X".format(row.offset),Modifier.weight(1f),fontFamily=FontFamily.Monospace)
                        Text(row.left?.let{"%02X".format(it)}?:"—",color=MaterialTheme.colorScheme.error,fontFamily=FontFamily.Monospace)
                        Text("→")
                        Text(row.right?.let{"%02X".format(it)}?:"—",color=MaterialTheme.colorScheme.primary,fontFamily=FontFamily.Monospace)
                    }
                }
                if(comparison.count>64)Note("First 64 differing positions shown. A missing byte is shown as —.")
            }
        }else snapshot?.let{loaded->
            if(mode=="Hex"){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("${loaded.bytes.size} bytes",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                    TextButton({offset=(offset-256).coerceAtLeast(0);offsetInput=offset.toString()},enabled=offset>0){Text("Previous")}
                    TextButton({offset+=256;offsetInput=offset.toString()},enabled=offset+256<loaded.bytes.size){Text("Next")}
                }
                Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())){
                    Text("OFFSET     HEX BYTES                                         ASCII",fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelSmall)
                    EditorX.hexRows(loaded.bytes,offset).forEach{row->
                        Text("%08X".format(row.offset)+"   "+EditorX.hex(row.bytes).padEnd(47)+"  "+row.ascii,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                    }
                }
                XField(offsetInput,{offsetInput=it;proposal=null},"Decimal byte offset",idle,limit=9)
                XField(patch,{patch=it;proposal=null},"Replacement hex bytes",idle,maxLines=3,limit=800)
                task("Preview byte patch",patch.isNotBlank()&&record.isEmpty()&&journalReady){
                    val start=requireNotNull(offsetInput.toIntOrNull()){"Enter a decimal offset"}
                    val after=EditorX.patch(loaded.bytes,start,EditorX.parseHex(patch))
                    proposal=EditorXByteEdit(loaded.path,loaded.bytes,after,false)
                    "Preview only: overwrite ${EditorX.parseHex(patch).size} existing bytes at offset $start"
                }
            }else{
                Text("Source encoding",style=MaterialTheme.typography.labelMedium)
                choices(EditorX.encodings,from){from=it;proposal=null;decoded=""}
                Text("Target encoding",style=MaterialTheme.typography.labelMedium)
                choices(EditorX.encodings,to){to=it;proposal=null;decoded=""}
                task("Preview strict conversion",from!=to&&record.isEmpty()&&journalReady){
                    val result=withContext(Dispatchers.Default){EditorX.convert(loaded.bytes,from,to)}
                    val value=withContext(Dispatchers.Default){EditorX.decode(result,to)}
                    decoded=value.take(4000);proposal=EditorXByteEdit(loaded.path,loaded.bytes,result,true)
                    "Exact reversible conversion · ${loaded.bytes.size} → ${result.size} bytes. No source written."
                }
                if(decoded.isNotBlank())XCode(decoded)
                Note("Ordinary source editing uses UTF-8. Converted legacy encodings may need another conversion before editing in the standard editor. No silent BOM insertion or removal.")
            }
        }
        proposal?.let{edit->
            val delta=remember(edit){EditorX.compare(edit.before,edit.after)}
            Text("Review · ${delta.count} changed byte positions",style=MaterialTheme.typography.titleSmall)
            XCode(delta.firstDifferences.take(24).joinToString("\n"){row->"%08X".format(row.offset)+"  "+(row.left?.let{"%02X".format(it)}?:"—")+" → "+(row.right?.let{"%02X".format(it)}?:"—")})
            task("Apply reviewed byte change",record.isEmpty()&&journalReady){
                check(!dirty()&&!pending){"Save editor drafts and finish pending transactions"}
                check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
                authorize(ChatTool.WRITE,"Write reviewed local byte change to "+edit.path)
                check(gate.review("Apply exact byte change?",edit.path+"\nOld SHA-256 "+contentId(edit.before)+"\nNew SHA-256 "+contentId(edit.after),"Apply"))
                try{
                    withGuardedLocalMutation{
                        withContext(NonCancellable+Dispatchers.IO){
                            check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
                            applyEditorXBytes(storage,records,edit,ProjectAiRuleMemory(app,workspace))
                        }
                    }
                    refresh(mapOf(edit.path to ActivityKind.EDITED))
                    snapshot=XByteSnapshot(edit.path,edit.after);proposal=null
                    "Verified exact new bytes."
                }finally{journalRefresh++}
            }
            TextButton({proposal=null},enabled=idle){Text("Discard proposal")}
        }
    }
}

@Composable
private fun Bench.editorXAnalysisPanel(mode:String){
    var sample by remember{mutableStateOf("")}
    var path by remember{mutableStateOf("")}
    var regex by remember{mutableStateOf("")}
    var ignoreCase by remember{mutableStateOf(false)}
    var format by remember{mutableStateOf("YAML")}
    var result by remember{mutableStateOf<List<EditorX.UnicodeIssue>>(emptyList())}
    var matches by remember{mutableStateOf<List<EditorX.RegexHit>?>(null)}
    var config by remember{mutableStateOf<EditorX.ConfigReport?>(null)}
    fun invalidate(){result=emptyList();matches=null;config=null}
    XStudioCard(mode,when(mode){"Unicode"->"Inspect invisible and non-ASCII code points";"Regex"->"Bounded local pattern playground";else->"Offline YAML 1.2 and TOML 1.0 parsing"},Icons.Outlined.FindInPage){
        if(mode!="Regex"){
            XField(path,{path=it},"Optional saved source path",idle)
            task("Load saved source",path.isNotBlank()){
                authorize(ChatTool.READ,path)
                val text=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path.trim()))}
                require(text.length<=65536){"Load text up to 64K characters"}
                sample=text;invalidate()
                "Loaded saved text."
            }
        }
        if(mode=="Regex"){
            XField(regex,{regex=it;invalidate()},"Regular expression",idle,limit=160,tag="editor-x-regex")
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(ignoreCase,{ignoreCase=it;invalidate()},enabled=idle);Text("Ignore case")}
        }else if(mode=="YAML/TOML")choices(listOf("YAML","TOML"),format){format=it;invalidate()}
        XField(sample,{sample=it;invalidate()},"Sample text",idle,8,tag="editor-x-sample",limit=if(mode=="Regex")512 else 65536)
        task("Analyze sample",sample.isNotEmpty()){
            val source=sample
            when(mode){
                "Unicode"->{result=withContext(Dispatchers.Default){EditorX.unicodeIssues(source)};"${result.size} reported code points (maximum 500)"}
                "Regex"->{matches=withContext(Dispatchers.Default){EditorX.regexHits(regex,source,ignoreCase)};"${matches.orEmpty().size} matches"}
                else->{config=withContext(Dispatchers.Default){EditorX.configValidate(format,source)};"${config?.entries} entries inspected"}
            }
        }
        result.take(100).forEach{issue->
            ListItem(headlineContent={Text("U+"+issue.codePoint.toString(16).uppercase().padStart(4,'0')+" · "+issue.kind)},
                supportingContent={Text(issue.name+" · UTF-16 offset "+issue.offset)})
        }
        if(mode=="Regex")matches?.let{hits->
            Text("${hits.size} matches",style=MaterialTheme.typography.titleSmall)
            hits.take(80).forEach{hit->XCode("[${hit.start}, ${hit.end})  "+hit.match,200)}
            Note("Simple expressions only; no lookaround, alternation, backreferences or repeated groups. Results use UTF-16 offsets.")
        }
        config?.let{report->
            Text(if(report.supported&&report.findings.isEmpty())"Configuration accepted" else if(report.supported)"Issues found" else "Not fully validated: safety limit",
                color=if(report.findings.isEmpty())MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            report.findings.forEach{Note(it)}
            Note("Bundled YAML 1.2 CoreSchema and TOML 1.0 parsers work offline. Input/depth limits apply; YAML aliases, custom tags and recursive structures are rejected. This checks syntax and parser constraints, not application-specific schema.")
        }
    }
}

@Composable
private fun Bench.editorXJsonPanel(){
    var path by remember{mutableStateOf("")}
    var snapshot by remember{mutableStateOf<XTextSnapshot?>(null)}
    var draft by remember{mutableStateOf("")}
    var rows by remember{mutableStateOf<List<EditorX.JsonTreeRow>>(emptyList())}
    var chosen by remember{mutableStateOf<List<String>?>(null)}
    var value by remember{mutableStateOf("null")}
    var name by remember{mutableStateOf("")}
    var operation by remember{mutableStateOf("Replace")}
    XStudioCard("JSON tree","Edit a selected typed node, then review exact source",Icons.Outlined.AccountTree){
        XField(path,{path=it;snapshot=null;rows=emptyList();chosen=null;draft=""},"JSON project path",idle,tag="editor-x-json-path")
        task("Load JSON tree",path.isNotBlank()){
            val sourcePath=path.trim();require(sourcePath.endsWith(".json",true))
            authorize(ChatTool.READ,sourcePath)
            val text=withContext(Dispatchers.IO){requireNotNull(projectText(storage,sourcePath))}
            rows=withContext(Dispatchers.Default){EditorX.jsonRows(text)}
            snapshot=XTextSnapshot(sourcePath,text);draft=text;chosen=null
            "Loaded ${rows.size} visible tree nodes."
        }
        snapshot?.let{loaded->
            rows.take(120).forEach{node->
                val selected=chosen==node.path
                Surface(shape=RoundedCornerShape(8.dp),color=if(selected)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                    modifier=Modifier.fillMaxWidth().padding(start=(min(node.path.size,8)*9).dp)){
                    TextButton({chosen=node.path;operation="Replace"},enabled=idle,modifier=Modifier.fillMaxWidth()){
                        Text(node.label.take(90)+" · "+node.kind+" · "+node.display,maxLines=2)
                    }
                }
            }
            if(rows.size>120)Note("First 120 of up to 300 tree nodes shown. Use a smaller document for deeper editing.")
            val target=chosen
            if(target!=null){
                Text("Selected: "+target.joinToString(" › ").ifBlank{"root"},style=MaterialTheme.typography.titleSmall)
                choices(listOf("Replace","Remove","Add field","Append item"),operation){operation=it}
                if(operation=="Add field")XField(name,{name=it},"New object key",idle,limit=240)
                if(operation!="Remove")XField(value,{value=it},"New JSON value (type matters)",idle,5,limit=65536)
                task("Update draft tree"){
                    val updated=withContext(Dispatchers.Default){EditorX.jsonEdit(draft,target,operation,name,value)}
                    rows=withContext(Dispatchers.Default){EditorX.jsonRows(updated)};draft=updated;chosen=null
                    "Draft changed. Project remains unchanged."
                }
            }
            if(draft!=loaded.text){
                XCode(Revision(loaded.path,loaded.text,draft).diff())
                task("Review and save JSON"){
                    val next=draft;check(!dirty()&&!pending)
                    check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
                    val edit=Revision(loaded.path,loaded.text,next)
                    check(gate.review("Save JSON tree?",edit.diff(),"Save"))
                    checkpoint();applyBatch(listOf(edit),true)
                    snapshot=XTextSnapshot(loaded.path,next)
                    "Saved and verified JSON source."
                }
            }
        }
    }
}

@Composable
private fun Bench.editorXStructurePanel(){
    var path by remember{mutableStateOf("")}
    var compared by remember{mutableStateOf("")}
    var result by remember{mutableStateOf<List<EditorX.StructuralChange>?>(null)}
    XStudioCard("Structural code comparison","Compare declarations, not just line positions",Icons.Outlined.AccountTree){
        XField(path,{path=it;result=null},"First source file",idle)
        XField(compared,{compared=it;result=null},"Second source file",idle)
        task("Compare parsed structures",path.isNotBlank()&&compared.isNotBlank()){
            val a=path.trim();val b=compared.trim()
            require(a.substringAfterLast('.')==b.substringAfterLast('.')){"Choose the same supported source language"}
            authorize(ChatTool.READ,"Compare $a and $b")
            val sources=withContext(Dispatchers.IO){requireNotNull(projectText(storage,a)) to requireNotNull(projectText(storage,b))}
            result=withContext(Dispatchers.Default){EditorX.structuralDiff(a,sources.first,sources.second)}
            "Compared recognized Kotlin, Java and JS/TS declarations; not a compiler-level semantic diff."
        }
        result?.let{rows->
            Text("${rows.size} recognized declaration changes",style=MaterialTheme.typography.titleSmall)
            rows.take(100).forEach{row->
                ListItem(headlineContent={Text(row.label)},supportingContent={Text("${row.state} · lines ${row.beforeLine?:"—"} → ${row.afterLine?:"—"}")})
            }
        }
    }
}

@Composable
private fun Bench.editorXUndoPanel(){
    var review by remember(run.workspace){mutableStateOf<List<Revision>>(emptyList())}
    var selected by remember(run.workspace){mutableStateOf<Set<String>>(emptySet())}
    XStudioCard("Cross-file undo","Reverse selected changed files against the existing source checkpoint",Icons.Outlined.History){
        Note("This restores actual changes since the current saved source checkpoint, not arbitrary editor keystrokes. Review each source; files created after the checkpoint are not removed by this panel.")
        task("Inspect checkpoint changes"){
            check(!dirty()&&!pending)
            authorize(ChatTool.READ,"Inspect local source checkpoint")
            inspect()
            review=changes.filter{it.before!=null}.map{it.reverse()}
            selected=emptySet()
            "${review.size} changed or missing eligible files can be restored."
        }
        review.take(100).forEach{edit->
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(edit.path in selected,{on->selected=if(on)selected+edit.path else selected-edit.path},enabled=idle);Text(edit.path)}
            if(edit.path in selected)XCode(edit.diff(),2000)
        }
        task("Undo selected files",selected.isNotEmpty()){
            check(!dirty()&&!pending)
            check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
            val batch=review.filter{it.path in selected};require(batch.isNotEmpty())
            check(gate.review("Undo ${batch.size} files?",batch.joinToString("\n\n"){it.diff()}.take(24000),"Undo selected"))
            applyBatch(batch,true);review=emptyList();selected=emptySet()
            "Verified undo of ${batch.size} source files."
        }
    }
}

@Composable
private fun Bench.editorXConflictPanel(){
    var path by remember{mutableStateOf("")}
    var loaded by remember{mutableStateOf<XTextSnapshot?>(null)}
    var local by remember{mutableStateOf("")}
    var current by remember{mutableStateOf<String?>(null)}
    var note by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    var change by remember{mutableIntStateOf(0)}
    DisposableEffect(run.storage){
        val subscription=run.storage.addChangeListener{scope.launch{change++}}
        onDispose{subscription.close()}
    }
    LaunchedEffect(loaded,change){
        val selected=loaded?:return@LaunchedEffect
        while(isActive){
            if(ChatTool.READ !in run.enabled()){current=null;note="Project read is disabled.";break}
            try{
                current=withContext(Dispatchers.IO){
                    require((findWorkspaceEntry(run.storage,selected.path)?.sizeBytes?:0L)<=128000){"Incoming source exceeds live draft size"}
                    projectText(run.storage,selected.path)
                }
                note=if(current==null)"File missing; this panel will not recreate it." else if(current!=selected.text)"Saved file changed outside this draft." else "Saved file matches the loaded base."
            }catch(e:CancellationException){throw e}catch(_:Exception){current=null;note="Could not read latest saved source."}
            delay(1500)
        }
    }
    XStudioCard("Live source conflict resolver","Detect actual saved changes while editing a private draft",Icons.Outlined.SyncProblem){
        XField(path,{path=it;loaded=null;local="";current=null;note=""},"Saved source path",idle)
        task("Open conflict-aware draft",path.isNotBlank()){
            val file=path.trim();authorize(ChatTool.READ,file)
            val text=withContext(Dispatchers.IO){requireNotNull(projectText(storage,file))}
            require(text.length<=32000){"Use a source of at most 32K characters"}
            loaded=XTextSnapshot(file,text);local=text;current=text
            "Loaded exact saved base."
        }
        loaded?.let{base->
            Text(note,style=MaterialTheme.typography.labelLarge,color=if(current!=base.text)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            XField(local,{local=it},"Local draft",idle,10,limit=32000)
            if(current!=null&&current!=base.text){
                Text("Incoming saved changes",style=MaterialTheme.typography.titleSmall)
                XCode(Revision(base.path,base.text,current).diff(),3000)
                Text("Your draft changes",style=MaterialTheme.typography.titleSmall)
                XCode(Revision(base.path,base.text,local).diff(),3000)
                task("Try nonoverlapping merge"){
                    val incoming=requireNotNull(current)
                    val merged=withContext(Dispatchers.Default){OfflineThreeWay.merge(base.text,local,incoming)}
                    if(merged==null)"Overlapping edits. Edit your local draft manually before saving."
                    else{require(merged.length<=32000);local=merged;loaded=XTextSnapshot(base.path,incoming);"Merged draft, not saved. Review exact changes."}
                }
                TextButton({local=current.orEmpty();loaded=XTextSnapshot(base.path,local)},enabled=idle&&(current?.length?:Int.MAX_VALUE)<=32000){Text("Use latest saved version")}
                TextButton({val incoming=current;if(incoming!=null&&incoming.length<=32000)loaded=XTextSnapshot(base.path,incoming)},enabled=idle&&(current?.length?:Int.MAX_VALUE)<=32000){Text("Keep manual draft against latest base")}
            }
            task("Review and save draft",current==base.text&&local!=base.text){
                check(!dirty()&&!pending){"Save the ordinary editor's drafts first"}
                check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode first"}
                val next=local;val edit=Revision(base.path,base.text,next)
                check(gate.review("Save conflict-aware draft?",edit.diff(),"Save"))
                checkpoint();applyBatch(listOf(edit),true);loaded=XTextSnapshot(base.path,next);current=next
                "Saved and verified exact draft."
            }
        }
    }
}
