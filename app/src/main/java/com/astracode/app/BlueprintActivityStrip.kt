package com.astracode.app

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass
import kotlinx.coroutines.delay

/**
 * Indeterminate because the real worker does not provide an exact percentage.
 * Never display for an idle or already-completed operation. Resource/reduced-motion
 * policy replaces animation with a static mark and the same readable state label.
 */
@Composable
internal fun BlueprintActivityStrip(active:Boolean,label:String,modifier:Modifier=Modifier,tag:String="blueprint-activity") {
    if (!active) return
    val animated=LocalAstraMotionAllowed.current
    val colors=MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().glass(radius=7).padding(horizontal=10.dp,vertical=7.dp)
        .semantics { liveRegion=LiveRegionMode.Polite }.testTag(tag),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(label,style=MaterialTheme.typography.labelMedium,color=colors.secondary)
        if(animated) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).testTag("$tag-motion"),color=colors.secondary,trackColor=colors.surfaceContainerHighest)
        else Box(Modifier.fillMaxWidth().height(3.dp).background(colors.outlineVariant)) {
            Box(Modifier.width(14.dp).fillMaxHeight().background(colors.secondary))
        }
    }
}

/**
 * The PTY doesn't report per-command completion. Pulse only for recently delivered
 * genuine output; never present a session's idle lifetime as a running task.
 * Reserve the same line height while idle so the TerminalView is not resized on output.
 */
@Composable
internal fun PtyOutputPulse(terminal:EmbeddedTerminal) {
    val stamp=terminal.outputStamp
    val open=terminal.session!=null&&!terminal.ended
    var recent by remember(terminal){mutableStateOf(false)}
    LaunchedEffect(stamp,open) {
        val elapsed=SystemClock.elapsedRealtime()-stamp
        recent=open&&stamp>0&&elapsed in 0L..700L
        if(recent){
            delay((700L-elapsed).coerceAtLeast(1L))
            recent=false
        }
    }
    Box(Modifier.fillMaxWidth().height(3.dp)) {
        if(recent) {
            val colors=MaterialTheme.colorScheme
            val mark=Modifier.fillMaxWidth().height(3.dp)
                .semantics { contentDescription="Receiving terminal output" }.testTag("pty-output-pulse")
            if(LocalAstraMotionAllowed.current) LinearProgressIndicator(mark,color=colors.secondary,trackColor=colors.surfaceContainerHighest)
            else Box(mark.background(colors.secondary))
        }
    }
}
