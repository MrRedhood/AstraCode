package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date

internal fun restoration(current:Map<String,String>, saved:Map<String,String>, exact:Boolean):List<Revision> =
    sourceChanges(current,saved).filter { exact || it.after!=null }

@Composable
internal fun Bench.revisions() {
    var slot by remember { mutableIntStateOf(1) }
    var diff by remember { mutableStateOf(emptyList<Revision>()) }
    var labels by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
    val id="snapshot-$slot"
    val exact=get("exact")=="on"
    LaunchedEffect(run) {
        labels=withContext(Dispatchers.IO) { run.records.read("snapshot-index") }
    }
    LaunchedEffect(id,exact) { diff=emptyList(); report="" }
    SectionHeading("Project time machine")
    Note("Five local restore points for eligible text sources. Large files, binaries and excluded folders stay outside the snapshot.")
    choices((1..5).map(Int::toString),slot.toString()) { slot=it.toInt() }
    Note(labels[id] ?: "Empty slot")
    input("tag","Snapshot name",60)
    task("Save snapshot",get("tag").isNotBlank()) {
        check(!dirty()) { "Save open buffers first" }
        val name=get("tag").trim()
        require(cleaned(name)==name)
        val previous=withContext(Dispatchers.IO) { records.read(id) }
        if (previous.isNotEmpty()) check(gate.review("Replace snapshot $slot?",labels[id].orEmpty(),"Replace"))
        val files=readSources()
        require(files.isNotEmpty()) { "No eligible text files" }
        val label="$name · ${files.size} files · "+DateFormat.getDateTimeInstance().format(Date())
        labels=withContext(Dispatchers.IO) {
            records.save(id,files)
            (records.read("snapshot-index")+(id to label)).also { records.save("snapshot-index",it) }
        }
        diff=emptyList()
        "Saved $label"
    }
    if (id !in labels) return
    flag("exact","Move additional eligible files to Trash on restore")
    task("Compare with saved version") {
        check(!dirty()) { "Save open buffers first" }
        val saved=withContext(Dispatchers.IO) { records.read(id) }
        require(saved.isNotEmpty())
        diff=withContext(Dispatchers.Default) { restoration(readSources(),saved,exact) }
        if (diff.isEmpty()) "No differences in selected files" else
            diff.joinToString("\n") { it.path+" · "+when {
                it.before==null -> "recreate"
                it.after==null -> "move to Trash"
                else -> "replace"
            } }+"\n\n"+diff.asSequence().take(6).joinToString("\n") { it.diff().take(2300) }
    }
    if (diff.isNotEmpty()) {
        val batch=diff
        task("Restore ${batch.size} files") {
            check(!prefs.getBoolean("chat-plan-$workspace",false)) { "Leave Plan mode first" }
            check(gate.review("Restore ${labels[id]}?",
                "A checkpoint will be created. Review the affected files.\n"+
                batch.joinToString("\n") { (if (it.after==null) "Trash · " else "Write · ")+it.path },"Restore"))
            checkpoint()
            applyBatch(batch,true)
            diff=emptyList()
            "Restored ${batch.size} files. Review the checkpoint in Source tools."
        }
    }
    task("Delete snapshot") {
        check(gate.review("Delete snapshot $slot?",labels[id].orEmpty(),"Delete"))
        labels=withContext(Dispatchers.IO) {
            records.save(id,emptyMap())
            (records.read("snapshot-index")-id).also { records.save("snapshot-index",it) }
        }
        diff=emptyList()
        "Deleted snapshot"
    }
}

@Composable
internal fun TimelinePlayer(events:List<String>) {
    if (events.isEmpty()) return
    var position by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var speed by remember { mutableIntStateOf(1) }
    val frame=position.coerceIn(events.indices)
    LaunchedEffect(playing,speed,events.size) {
        if (playing) {
            while (position<events.lastIndex) {
                delay(1800L/speed)
                position++
            }
            playing=false
        }
    }
    Row {
        TextButton({
            if (frame==events.lastIndex) position=0
            playing=!playing
        }) { Text(if (playing) "Pause" else "Replay") }
        TextButton({speed=if (speed==4) 1 else speed*2}) {Text("${speed}×")}
        TextButton({playing=false;position=events.lastIndex}) {Text("Latest")}
    }
    if (events.size>1) Slider(frame.toFloat(),{ playing=false;position=it.toInt() },valueRange=0f..events.lastIndex.toFloat())
    Text("Event ${frame+1} of ${events.size}",style=MaterialTheme.typography.labelLarge)
    Note(events[frame])
    HorizontalDivider()
}
