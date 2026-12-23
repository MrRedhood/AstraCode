package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private val motionDraftSaver=listSaver<MotionDraft,String>(
    save={ draft -> listOf(draft.name,draft.duration.toString(),draft.save().getValue("frames")) },
    restore={ parts -> runCatching { MotionDraft.restore(mapOf("version" to "1","name" to parts[0],"duration" to parts[1],"frames" to parts[2])) }.getOrNull() })

@Composable
internal fun MotionTimelineEditor(run:DevelopmentRun,owner:CoroutineScope) {
    var opened by rememberSaveable(run.workspace) { mutableStateOf(false) }
    var draft by rememberSaveable(run.workspace,stateSaver=motionDraftSaver) { mutableStateOf(MotionDraft()) }
    var name by rememberSaveable(run.workspace) { mutableStateOf("astra_motion") }
    var module by rememberSaveable(run.workspace) { mutableStateOf("app") }
    var css by rememberSaveable(run.workspace) { mutableStateOf(false) }
    var current by rememberSaveable(run.workspace) { mutableStateOf(0f) }
    var selected by rememberSaveable(run.workspace) { mutableStateOf(0) }
    var playing by remember(run.workspace) { mutableStateOf(false) }
    var ready by rememberSaveable(run.workspace) { mutableStateOf(false) }
    var message by rememberSaveable(run.workspace) { mutableStateOf("") }
    ActionRow("Animation timeline","Create and play a project keyframe animation offline",{ opened=!opened;playing=false })
    if(!opened)return
    val idle=run.loaded && !run.active && !run.pending && ready
    LaunchedEffect(run.workspace) {
        if(ready)return@LaunchedEffect
        try {
            withContext(Dispatchers.IO) { MotionDraft.restore(run.records.read("visual-motion-draft")) }?.let {
                draft=it;name=it.name
            }
            ready=true
        } catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){message="Could not restore animation draft. Existing record was not overwritten."}
    }
    LaunchedEffect(playing,draft) {
        if(playing) {
            val start=withFrameNanos { it }
            current=0f
            while(current<100f) {
                current=withFrameNanos { ((it-start)/1_000_000f/draft.duration*100f).coerceAtMost(100f) }
            }
            playing=false
        }
    }
    Text("Keyframes · ${draft.duration} ms",style=MaterialTheme.typography.titleMedium)
    Box(Modifier.fillMaxWidth().height(150.dp).background(MaterialTheme.colorScheme.surfaceVariant),contentAlignment=Alignment.Center) {
        val sample=draft.sample(current)
        Surface(Modifier.size(64.dp).graphicsLayer { alpha=sample.opacity;scaleX=sample.scale;scaleY=sample.scale;rotationZ=sample.rotation },
            color=MaterialTheme.colorScheme.primary,shape=MaterialTheme.shapes.medium) {}
    }
    Slider(current,{ playing=false;current=it },valueRange=0f..100f,modifier=Modifier.testTag("motion-scrub"))
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button({ playing=!playing },enabled=idle) { Text(if(playing)"Pause" else "Play from start") }
        OutlinedButton({ playing=false;current=0f },enabled=idle) { Text("Reset playhead") }
        Text("${(current*draft.duration/100).roundToInt()} ms")
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        draft.frames.forEach { frame ->
            FilterChip(selected==frame.at,{ selected=frame.at;playing=false;current=frame.at.toFloat() },{Text("${frame.at}%")})
        }
    }
    val frame=draft.frames.first { it.at==selected }
    fun replace(next:MotionFrame) {
        playing=false
        draft=draft.copy(frames=draft.frames.map { if(it.at==selected)next else it }.sortedBy { it.at })
        selected=next.at;current=selected.toFloat()
    }
    @Composable fun control(label:String,value:Int,range:IntRange,change:(Int)->Unit) {
        Text("$label: $value")
        Slider(value.toFloat(),{change(it.roundToInt())},enabled=idle,valueRange=range.first.toFloat()..range.last.toFloat())
    }
    if(selected !in listOf(0,100)) {
        val index=draft.frames.indexOf(frame)
        val low=draft.frames[index-1].at+1;val high=draft.frames[index+1].at-1
        if(low<high)control("Position %",selected,low..high) { replace(frame.copy(at=it)) }
    }
    control("Opacity %",frame.opacity,0..100) { replace(frame.copy(opacity=it)) }
    control("Scale %",frame.scale,50..150) { replace(frame.copy(scale=it)) }
    control("Rotation degrees",frame.rotation,-180..180) { replace(frame.copy(rotation=it)) }
    control("Duration ms",draft.duration,200..5000) { playing=false;draft=draft.copy(duration=it) }
    val at=current.roundToInt()
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        OutlinedButton({
            val sample=draft.sample(at.toFloat())
            val next=MotionFrame(at,(sample.opacity*100).roundToInt(),(sample.scale*100).roundToInt(),sample.rotation.roundToInt())
            draft=draft.copy(frames=(draft.frames+next).sortedBy { it.at });selected=at;playing=false
        },enabled=idle && draft.frames.size<12 && draft.frames.none { it.at==at }) { Text("Add at playhead") }
        OutlinedButton({
            draft=draft.copy(frames=draft.frames.filterNot { it.at==selected });selected=0;current=0f;playing=false
        },enabled=idle && selected !in listOf(0,100)) { Text("Remove frame") }
    }
    OutlinedTextField(name,{name=it.take(40)},label={Text("Animation name")},singleLine=true,enabled=idle)
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        FilterChip(!css,{css=false},{Text("Android animator XML")})
        FilterChip(css,{css=true},{Text("Web CSS")})
    }
    if(!css)OutlinedTextField(module,{module=it.take(60)},label={Text("Android module")},singleLine=true,enabled=idle)
    val output=runCatching { draft.copy(name=name) }.getOrNull()
    val path=if(css)"$name.css" else "$module/src/main/res/animator/$name.xml"
    val code=output?.let{if(css)it.cssAnimation() else it.androidAnimator()}.orEmpty()
    Note(if(css)"Add the generated CSS file to your web app and use .$name on a component. Reduced-motion browsers get a 1 ms duration."
        else "Load the generated animator using AnimatorInflater and call setTarget(view). Preview is linear opacity, scale and rotation; project code must attach the animator.")
    if(code.isNotEmpty())SelectionContainer { Text(code,Modifier.heightIn(max=220.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall) }
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        OutlinedButton({
            val saved=requireNotNull(output)
            run.launch(owner,"Save animation draft") {
                withContext(Dispatchers.IO) { records.save("visual-motion-draft",saved.save()) }
                message="Saved encrypted workspace draft. No project file changed."
            }
        },enabled=idle && output!=null) { Text("Save draft") }
        Button({
            val exact=code;val target=path
            run.launch(owner,"Export animation") {
                val prior=withContext(Dispatchers.IO) { projectText(storage,target) }
                require(prior==null || prior==exact) { "File already exists. Choose a new name to avoid overwriting source." }
                if(prior==null) {
                    check(gate.review("Create animation resource?",target+"\n\n"+exact,"Create file"))
                    checkpoint()
                    applyBatch(listOf(Revision(target,null,exact)),false)
                }
                message="Animation source saved: $target"
            }
        },enabled=idle && output!=null && runCatching { module.matches(Regex("[A-Za-z0-9_-]{1,60}")) || css }.getOrDefault(false)) { Text("Create file") }
    }
    Note(message)
}
