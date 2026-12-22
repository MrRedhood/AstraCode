package com.astracode.app

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun MascotStudio(accent: Color, close: () -> Unit) {
    var selected by remember { mutableStateOf(MascotPose.TapWake) }
    var playing by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    AlertDialog(onDismissRequest = close, title = { Text("AstraBot animation studio") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AstraBot(Expression.Blink, Modifier.size(72.dp).testTag("mascot-preview"),
                    active = playing && !reducedMotion, accentColor = accent, pose = selected, announce = false)
                Column {
                    Text(selected.label, style = MaterialTheme.typography.titleSmall)
                    Text("Preview only. No AI or tools run.")
                }
            }
            if (reducedMotion) Text("System reduced motion is on. Showing a still preview.")
            else TextButton(onClick = { playing = !playing }) { Text(if (playing) "Pause preview" else "Play preview") }
            LazyColumn(Modifier.heightIn(max = 225.dp)) {
                items(MascotPose.entries, key = { it.name }) { pose ->
                    FilterChip(selected = selected == pose, onClick = { selected = pose },
                        label = { Text(pose.label) }, modifier = Modifier.testTag("mascot-pose-" + pose.name))
                }
            }
        }
    },confirmButton = { TextButton(onClick = close) { Text("Close") } })
}
