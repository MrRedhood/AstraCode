package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

private suspend fun <T> debuggerIo(debugger:AndroidVisualDebugger,block:()->T):T=suspendCancellableCoroutine{continuation->
    val job=CoroutineScope(Dispatchers.IO).launch{continuation.resumeWith(runCatching(block))}
    continuation.invokeOnCancellation{debugger.close();job.cancel()}
}
@Composable
internal fun Bench.visualDebuggerPanel(serial:String,pkg:String,ready:Boolean){
    var debugger by remember(serial,pkg){mutableStateOf<AndroidVisualDebugger?>(null)}
    var paused by remember(serial,pkg){mutableStateOf(false)}
    var threads by remember(serial,pkg){mutableStateOf<List<DebugThread>>(emptyList())}
    var selectedThread by remember(serial,pkg){mutableStateOf<Long?>(null)}
    var frames by remember(serial,pkg){mutableStateOf<List<DebugStackFrame>>(emptyList())}
    var selectedFrame by remember(serial,pkg){mutableStateOf<DebugStackFrame?>(null)}
    var locals by remember(serial,pkg){mutableStateOf<List<DebugLocal>>(emptyList())}
    var binaryClass by remember(serial,pkg){mutableStateOf("")}
    var line by remember(serial,pkg){mutableStateOf("")}
    var armed by remember(serial,pkg){mutableStateOf(false)}
    var sourceChoices by remember(serial,pkg){mutableStateOf<List<DebugSourceCandidate>>(emptyList())}
    var chosenSource by remember(serial,pkg){mutableStateOf<DebugSourceCandidate?>(null)}
    var sourcePeek by remember(serial,pkg){mutableStateOf<DebugSourcePeek?>(null)}
    var pendingOpen by remember(serial,pkg){mutableStateOf<DebugSourcePeek?>(null)}
    var navigationNote by remember(serial,pkg){mutableStateOf("")}
    var presetName by remember(serial,pkg){mutableStateOf("")}
    var presets by remember(run.workspace){mutableStateOf<List<DebugBreakpointPreset>>(emptyList())}
    var presetsReady by remember(run.workspace){mutableStateOf(false)}
    var presetsError by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace){
        try{presets=withContext(Dispatchers.IO){decodeDebugBreakpointPresets(run.records.read(debugBreakpointPresetsSlot))};presetsReady=true}
        catch(e:CancellationException){throw e}catch(_:Exception){presetsError="Saved breakpoint presets were not readable. No records overwritten.";presetsReady=false}
    }
    LaunchedEffect(run.active,pendingOpen){
        val target=pendingOpen
        if(!run.active&&target!=null){
            if(ChatTool.READ !in run.enabled()){navigationNote="Project read disabled; source not opened.";pendingOpen=null}
            else {
                val current=withContext(Dispatchers.IO){runCatching{projectText(run.storage,target.path)}.getOrNull()}
                pendingOpen=null
                if(current!=null&&contentId(current.toByteArray())==target.digest)run.latest?.invoke()?.jump?.invoke(target.path,target.line)
                else navigationNote="Source changed after detaching. Open the current source manually."
            }
        }
    }
    val activeDebugger by rememberUpdatedState(debugger)
    DisposableEffect(serial,pkg){onDispose{
        activeDebugger?.let{ d->CoroutineScope(Dispatchers.IO).launch{runCatching{d.dispose()};d.close()} }
    }}
    fun clearSourcePeek(){sourceChoices=emptyList();chosenSource=null;sourcePeek=null}
    fun clearFrames(){frames=emptyList();selectedFrame=null;locals=emptyList();clearSourcePeek()}
    fun reset(){
        threads=emptyList();selectedThread=null;clearFrames();armed=false;paused=false
    }
    suspend fun <T> operate(d:AndroidVisualDebugger,block:()->T):T{
        try{
            val result=debuggerIo(d,block)
            paused=d.paused
            d.eventThread?.let{selectedThread=it}
            return result
        }catch(error:Throwable){
            d.close();debugger=null;reset();throw error
        }
    }
    SectionHeading("Visual JDWP debugger")
    Note("Attach only to the selected running debuggable test application through the local loopback ADB server. Compatible loaded Java/Kotlin classes with debug metadata support one-shot line breakpoints, pause/resume, stepping, stack frames and primitive local variables. Pausing may stop app UI; do not use on a production or sensitive app. No evaluation, object-content reads, field writes, root, port forwarding or retained debug values. On error/timeout the socket disconnects; confirm the app resumes.")
    XStudioCard("Breakpoint library","Reusable project-local class and line presets; never armed automatically",Icons.Outlined.Bookmark){
        OutlinedTextField(binaryClass,{binaryClass=it.take(240)},label={Text("Loaded binary class, e.g. com.example.MainActivity")},singleLine=true,enabled=idle,modifier=Modifier.fillMaxWidth().testTag("debug-preset-class"))
        OutlinedTextField(line,{line=it.filter(Char::isDigit).take(7)},label={Text("Exact executable source line")},singleLine=true,enabled=idle,modifier=Modifier.fillMaxWidth().testTag("debug-preset-line"))
        OutlinedTextField(presetName,{presetName=it.take(80)},label={Text("Optional preset label")},singleLine=true,enabled=idle,modifier=Modifier.fillMaxWidth())
        if(presetsError.isNotBlank())Note(presetsError)
        val validPreset=runCatching{DebugBreakpointPreset(pkg,binaryClass,line.toInt(),presetName.trim().ifBlank{binaryClass.takeLast(60)+":"+line})}.isSuccess
        task("Save breakpoint preset",presetsReady&&validPreset){
            val preset=DebugBreakpointPreset(pkg,binaryClass,requireNotNull(line.toIntOrNull()),presetName.trim().ifBlank{binaryClass.takeLast(60)+":"+line})
            presets=withContext(Dispatchers.IO){
                val old=decodeDebugBreakpointPresets(records.read(debugBreakpointPresetsSlot))
                records.save(debugBreakpointPresetsSlot,encodeDebugBreakpointPresets(updateDebugBreakpointPresets(old,preset)))
                decodeDebugBreakpointPresets(records.read(debugBreakpointPresetsSlot))
            }
            "Saved class and line locally. No breakpoint armed."
        }
        val matching=presets.filter{it.packageName==pkg}
        if(matching.isEmpty())Note("No saved presets for the selected application.")
        matching.forEach{preset->
            Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                    TextButton({binaryClass=preset.binaryClass;line=preset.line.toString();presetName=preset.label},enabled=idle,modifier=Modifier.weight(1f)){
                        Column(Modifier.fillMaxWidth()){Text(preset.label);Text(preset.binaryClass+": "+preset.line,style=MaterialTheme.typography.bodySmall)}
                    }
                    IconButton({
                        action("Remove breakpoint preset"){
                            check(gate.review("Remove saved breakpoint preset?",preset.label+"\nOnly the saved preset is removed; an already armed debug breakpoint is unchanged.","Remove preset"))
                            presets=withContext(Dispatchers.IO){
                                val old=decodeDebugBreakpointPresets(records.read(debugBreakpointPresetsSlot))
                                records.save(debugBreakpointPresetsSlot,encodeDebugBreakpointPresets(old.filter{it.id!=preset.id}))
                                decodeDebugBreakpointPresets(records.read(debugBreakpointPresetsSlot))
                            }
                            "Removed local preset."
                        }
                    },enabled=idle){Icon(Icons.Outlined.DeleteOutline,"Remove breakpoint preset")}
                }
            }
        }
        if(presets.size>matching.size)Note("Other app presets remain separate in this workspace.")
        if(!presetsReady&&presetsError.isNotBlank())task("Review reset of unreadable presets"){
            check(gate.review("Delete unreadable preset metadata?","Only saved breakpoint class/line presets in this project are removed. A running debugger is unchanged.","Delete presets"))
            withContext(Dispatchers.IO){records.save(debugBreakpointPresetsSlot,emptyMap());check(records.read(debugBreakpointPresetsSlot).isEmpty())}
            presets=emptyList();presetsReady=true;presetsError=""
            "Preset metadata reset."
        }
        Note("Saving or choosing a preset does not contact a device. Attach and explicitly review the breakpoint below to arm it.")
    }
    if(navigationNote.isNotBlank())Note(navigationNote)
    if(debugger==null){
        task("Review and attach debugger",ready){
            require(ChatTool.TERMINAL in enabled())
            check(gate.review("Attach debugger to selected test app?",pkg+" on "+serial+"\nOnly local ADB and the exact running debuggable process. Debugger can pause its threads; attached app may briefly stop responding. No code, file or data changes.","Attach"))
            var created:AndroidVisualDebugger?=null
            try{
                withContext(Dispatchers.IO){created=AndroidVisualDebugger.attachApp(serial,pkg)}
                val exact=requireNotNull(created)
                debugger=exact;paused=exact.paused;selectedThread=exact.eventThread;created=null
                "JDWP handshake completed. "+if(paused)"Debuggee initially suspended." else "Debuggee running."
            }finally{created?.close()}
        }
        return
    }
    val d=requireNotNull(debugger)
    Note(if(paused)"Debuggee paused · inspect selected thread or resume." else "Debuggee connected · running.")
    task("Detach and restore execution"){
        try{debuggerIo(d){d.dispose()}}finally{d.close();debugger=null;reset()}
        "Debugger detached."
    }
    task(if(paused)"Resume app" else "Pause app"){
        require(ChatTool.TERMINAL in enabled())
        if(paused){operate(d){d.resume()};clearFrames()}
        else{
            check(gate.review("Pause selected debug app?",pkg+" on "+serial+". All app threads may stop until Resume/Detach.","Pause"))
            operate(d){d.pause()}
        }
        if(paused)"App paused." else "Resume sent."
    }
    task("List app threads"){
        require(ChatTool.TERMINAL in enabled())
        threads=operate(d){d.threads()}
        "Listed "+threads.size+" debuggee threads."
    }
    Row(Modifier.horizontalScroll(rememberScrollState())){
        threads.forEach{thread->FilterChip(selectedThread==thread.id,{selectedThread=thread.id;clearFrames()},{Text(thread.name)},enabled=idle)}
    }
    task("Review one-shot breakpoint",!armed && binaryClass.isNotBlank() && (line.toIntOrNull() ?:0)>0){
        require(ChatTool.TERMINAL in enabled())
        val target=binaryClass;val number=requireNotNull(line.toIntOrNull())
        check(gate.review("Set one-shot breakpoint?",target+":"+number+" in "+pkg+". This will pause all target app threads when reached.","Set breakpoint"))
        val where=operate(d){d.setBreakpoint(target,number)}
        armed=true
        "Breakpoint accepted at code index "+where.index+". Resume if paused, then trigger the app behavior and wait for stop."
    }
    task("Clear breakpoint",armed){operate(d){d.clearBreakpoint()};armed=false;"Breakpoint cleared."}
    task("Wait for breakpoint (15 seconds)",armed && !paused){
        require(ChatTool.TERMINAL in enabled())
        val hit=operate(d){d.awaitStop()}
        armed=false;selectedThread=hit.thread;clearFrames()
        "Breakpoint/step event received; paused."
    }
    task("Read selected stack",paused && selectedThread!=null){
        require(ChatTool.TERMINAL in enabled())
        frames=operate(d){d.stack(requireNotNull(selectedThread))}
        selectedFrame=frames.firstOrNull();locals=emptyList();clearSourcePeek()
        "Read "+frames.size+" frames."
    }
    frames.forEach{frame->
        TextButton({selectedFrame=frame;locals=emptyList();clearSourcePeek()},enabled=idle){Text((if(selectedFrame==frame)"✓ " else "")+frame.label)}
    }
    selectedFrame?.takeIf{paused}?.let{frame->
        XStudioCard("Stack source peek","Inspect saved source without releasing the paused debuggee",Icons.Outlined.Code){
            Text(frame.label,style=MaterialTheme.typography.titleSmall)
            val metadata=frame.binaryClass!=null&&frame.sourceFile!=null&&frame.sourceLine!=null
            if(metadata)Note("JDWP reports "+frame.sourceFile+":"+frame.sourceLine+" for "+frame.binaryClass+". This is pathless metadata; the installed build's exact source digest is not reported.")
            else Note("This frame has no complete source metadata. It may be native, stripped or unsupported; no line is guessed.")
            task("Locate source for selected stack frame",metadata){
                authorize(ChatTool.READ,"Find saved Java/Kotlin source candidates for the selected JDWP frame")
                val inventory=withContext(Dispatchers.IO){requireNotNull(chatSnapshot(storage)){"Could not scan project inventory"}}
                sourceChoices=withContext(Dispatchers.Default){debugSourceCandidates(frame,inventory.keys)}
                chosenSource=sourceChoices.singleOrNull();sourcePeek=null
                "Found "+sourceChoices.size+" saved candidates. Choose and inspect; no external path opened."
            }
            if(sourceChoices.isEmpty()&&metadata)Note("No candidate selected. Locate source to match the reported package and filename.")
            sourceChoices.forEach{candidate->
                Surface(onClick={chosenSource=candidate;sourcePeek=null},enabled=idle,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(10.dp),
                    color=if(chosenSource==candidate)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest){
                    Column(Modifier.padding(10.dp)){
                        Text(candidate.path,style=MaterialTheme.typography.titleSmall)
                        Text(if(candidate.packagePathMatch)"Reported package/path candidate" else "Filename-only match; verify package",style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            chosenSource?.let{candidate->
                task("Inspect current frame source"){
                    authorize(ChatTool.READ,candidate.path)
                    check(paused&&selectedFrame==frame){"Debug frame changed"}
                    sourcePeek=withContext(Dispatchers.IO){loadDebugSourcePeek(storage,frame,candidate)}
                    "Read current saved source excerpt without resuming the debuggee."
                }
            }
            sourcePeek?.let{peek->
                if(!peek.packageMatches)Note("Saved package differs from the reported binary class. This is only a filename candidate.")
                Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest){
                    SelectionContainer{Text(peek.excerpt,Modifier.fillMaxWidth().padding(10.dp),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                }
                TextButton({binaryClass=frame.binaryClass.orEmpty();line=peek.line.toString()},enabled=idle&&peek.packageMatches){
                    Text("Fill breakpoint input from this frame")
                }
                task("Detach debugger and open source",peek.packageMatches&&run.latest?.invoke()?.jump!=null){
                    check(gate.review("Detach before opening source?", "Leave the paused debugger, dispose its JDWP connection and open "+peek.path+":"+peek.line+". The app should resume; this ends the debug session.","Detach and open"))
                    check(withContext(Dispatchers.IO){projectText(storage,peek.path)?.let{contentId(it.toByteArray())}}==peek.digest){"Saved source changed; inspect again"}
                    try{debuggerIo(d){d.dispose()}}finally{d.close();debugger=null;reset()}
                    pendingOpen=peek
                    "Debugger detached; opening verified current saved source after the task finishes."
                }
            }
        }
    }
    task("Read primitive locals",paused && selectedFrame!=null && selectedThread!=null){
        require(ChatTool.TERMINAL in enabled())
        check(gate.review("Read local variables in selected debug frame?","Primitive values can contain private test data. Values are shown in this view only; no model sharing or saved file.","Read locals"))
        val frame=requireNotNull(selectedFrame);val thread=requireNotNull(selectedThread)
        locals=operate(d){d.locals(thread,frame)}
        "Read "+locals.size+" visible local entries."
    }
    locals.forEach{local->Note(local.name+" · "+local.signature+" = "+local.value)}
    if(paused && selectedThread!=null){
        Row(Modifier.horizontalScroll(rememberScrollState())){
            listOf("Step into","Step over","Step out").forEachIndexed{depth,label->
                TextButton({
                    action(label){
                        require(ChatTool.TERMINAL in enabled())
                        val thread=requireNotNull(selectedThread)
                        val hit=operate(d){d.step(thread,depth)}
                        selectedThread=hit.thread;frames=emptyList();selectedFrame=null;locals=emptyList()
                        "$label event received; paused."
                    }
                },enabled=idle){Text(label)}
            }
        }
    }
}
