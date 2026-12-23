package com.astracode.app

import androidx.compose.foundation.horizontalScroll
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
    val activeDebugger by rememberUpdatedState(debugger)
    DisposableEffect(serial,pkg){onDispose{
        activeDebugger?.let{ d->CoroutineScope(Dispatchers.IO).launch{runCatching{d.dispose()};d.close()} }
    }}
    fun reset(){
        threads=emptyList();selectedThread=null;frames=emptyList();selectedFrame=null;locals=emptyList();armed=false;paused=false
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
        if(paused){operate(d){d.resume()};frames=emptyList();locals=emptyList();selectedFrame=null}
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
        threads.forEach{thread->FilterChip(selectedThread==thread.id,{selectedThread=thread.id;frames=emptyList();locals=emptyList();selectedFrame=null},{Text(thread.name)},enabled=idle)}
    }
    OutlinedTextField(binaryClass,{binaryClass=it.take(240)},label={Text("Loaded binary class, e.g. com.example.MainActivity")},singleLine=true,enabled=idle)
    OutlinedTextField(line,{line=it.filter(Char::isDigit).take(7)},label={Text("Exact executable source line")},singleLine=true,enabled=idle)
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
        armed=false;selectedThread=hit.thread;frames=emptyList();locals=emptyList();selectedFrame=null
        "Breakpoint/step event received; paused."
    }
    task("Read selected stack",paused && selectedThread!=null){
        require(ChatTool.TERMINAL in enabled())
        frames=operate(d){d.stack(requireNotNull(selectedThread))}
        selectedFrame=frames.firstOrNull();locals=emptyList()
        "Read "+frames.size+" frames."
    }
    frames.forEach{frame->
        TextButton({selectedFrame=frame;locals=emptyList()},enabled=idle){Text((if(selectedFrame==frame)"✓ " else "")+frame.label)}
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
