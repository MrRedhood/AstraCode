package com.astracode.app

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun MascotStudio(accent: Color, saved: List<IdlePoseBeat>, accessory: RobotAccessory,
    save: (List<IdlePoseBeat>) -> Unit, close: () -> Unit) {
    var selected by remember { mutableStateOf(MascotPose.TapWake) }
    var playing by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    var editing by remember { mutableStateOf(false) }
    var playingSequence by remember { mutableStateOf(false) }
    var draft by remember(saved) { mutableStateOf(saved) }
    var frame by remember { mutableStateOf(MascotPose.Blink) }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    LaunchedEffect(editing,playingSequence,draft,reducedMotion) {
        frame = draft.firstOrNull()?.pose ?: MascotPose.Blink
        if (editing && playingSequence && !reducedMotion && draft.isNotEmpty()) {
            while (true) for (beat in draft) {
                frame = beat.pose
                delay(beat.milliseconds.toLong())
            }
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("AstraBot animation studio") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!editing,{ editing = false },{ Text("Pose gallery") })
                FilterChip(editing,{ editing = true },{ Text("Idle sequence") })
            }
            val shown = if (editing) frame else selected
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AstraBot(Expression.Blink, Modifier.size(72.dp).testTag("mascot-preview"),
                    active = (if (editing) playingSequence else playing) && !reducedMotion,
                    accentColor = accent, pose = shown, announce = false, accessory = accessory)
                Column {
                    Text(shown.label, style = MaterialTheme.typography.titleSmall)
                    Text("Preview only. No AI or tools run.")
                }
            }
            if (reducedMotion) Text("System reduced motion is on. Showing a still preview.")
            else if (editing) TextButton(onClick = { playingSequence = !playingSequence },enabled = draft.isNotEmpty()) {
                Text(if (playingSequence) "Pause sequence" else "Preview sequence")
            } else TextButton(onClick = { playing = !playing }) { Text(if (playing) "Pause preview" else "Play preview") }
            if (editing) {
                IdlePoseBuilder(draft) { draft = it }
            } else LazyColumn(Modifier.heightIn(max = 225.dp)) {
                items(MascotPose.entries, key = { it.name }) { pose ->
                    FilterChip(selected = selected == pose, onClick = { selected = pose },
                        label = { Text(pose.label) }, modifier = Modifier.testTag("mascot-pose-" + pose.name))
                }
            }
        }
    },confirmButton = {
        if (editing) TextButton(onClick = { save(draft); close() },enabled = draft.isNotEmpty(),
            modifier = Modifier.testTag("apply-idle-sequence")) { Text("Use idle sequence") }
        else TextButton(onClick = close) { Text("Close") }
    }, dismissButton = {
        if (editing) TextButton(onClick = close) { Text("Cancel") }
    })
}

@Composable
private fun IdlePoseBuilder(beats: List<IdlePoseBeat>, update: (List<IdlePoseBeat>) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column {
            TextButton(onClick = { adding = true },enabled = beats.size < MAX_IDLE_POSE_BEATS,
                modifier = Modifier.testTag("idle-sequence-add")) { Text("Add pose") }
            DropdownMenu(adding,{ adding = false }) {
                mascotIdlePoses.forEach { pose ->
                    DropdownMenuItem(text = { Text(pose.label) }, onClick = {
                        adding = false
                        if(beats.size<MAX_IDLE_POSE_BEATS)update(beats + IdlePoseBeat(pose))
                    }, modifier = Modifier.testTag("idle-sequence-add-" + pose.name))
                }
            }
        }
        TextButton(onClick = { update(emptyList()) },enabled = beats.isNotEmpty(),
            modifier = Modifier.testTag("idle-sequence-clear")) { Text("Start blank") }
        TextButton(onClick = { update(defaultIdlePoseSequence) }) { Text("Defaults") }
    }
    Text("Used only while AstraBot is idle. Activity and reduced-motion settings take priority.",
        style = MaterialTheme.typography.bodySmall)
    LazyColumn(Modifier.heightIn(max = 171.dp).fillMaxWidth()) {
        items(beats.size) { i ->
            val beat = beats[i]
            Column {
                Text("${i+1}. ${beat.pose.label}",style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(onClick = {
                        update(beats.toMutableList().apply {
                            val duration = IdlePoseDurations[(IdlePoseDurations.indexOf(beat.milliseconds)+1) % IdlePoseDurations.size]
                            set(i, beat.copy(milliseconds = duration))
                        })
                    }, modifier = Modifier.testTag("idle-sequence-duration-$i")) { Text("${beat.milliseconds/1000f}s") }
                    TextButton(onClick = { update(moveIdlePoseBeat(beats,i,-1)) },enabled = i > 0,
                        modifier = Modifier.testTag("idle-sequence-up-$i")) { Text("Earlier") }
                    TextButton(onClick = { update(moveIdlePoseBeat(beats,i,1)) },enabled = i < beats.lastIndex,
                        modifier = Modifier.testTag("idle-sequence-down-$i")) { Text("Later") }
                    TextButton(onClick = { update(beats.filterIndexed { index,_ -> index != i }) },
                        modifier = Modifier.testTag("idle-sequence-remove-$i")) { Text("Remove") }
                }
            }
        }
    }
}
