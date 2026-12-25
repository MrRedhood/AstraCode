package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.connectors.ProjectClonePhase
import com.astracode.connectors.ProjectCloneProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicReference

private enum class CloneExecution { RUNNING, CANCELLING, PUBLISHING }
internal data class CloneRunSnapshot(
    val progress:ProjectCloneProgress, val canCancel:Boolean, val stopping:Boolean, val elapsedSeconds:Long
)

/** Worker progress is immutable and sampled on the UI thread; cancelling never
 * races with publication of an already approved, fully checked-out project. */
internal class CloneRunControl {
    private val state=AtomicReference(CloneExecution.RUNNING)
    private val latest=AtomicReference(ProjectCloneProgress(ProjectClonePhase.PREPARING))
    private val started=System.nanoTime()

    fun report(progress:ProjectCloneProgress) {
        if(state.get()==CloneExecution.RUNNING)latest.updateAndGet { previous ->
            // Late sideband progress cannot take the UI back to an older
            // phase or overwrite the atomic publication boundary.
            if(progress.phase.ordinal>=previous.phase.ordinal)progress else previous
        }
    }

    fun isCancelled()=state.get()==CloneExecution.CANCELLING
    fun requestCancel()=state.compareAndSet(CloneExecution.RUNNING,CloneExecution.CANCELLING)

    fun beginPublication() {
        if(!state.compareAndSet(CloneExecution.RUNNING,CloneExecution.PUBLISHING))
            throw CancellationException("Project clone cancelled before publication")
        latest.set(ProjectCloneProgress(ProjectClonePhase.PUBLISHING))
    }

    fun snapshot():CloneRunSnapshot {
        val current=state.get()
        return CloneRunSnapshot(latest.get(),current==CloneExecution.RUNNING,current==CloneExecution.CANCELLING,
            ((System.nanoTime()-started)/1_000_000_000L).coerceAtLeast(0L))
    }
}

@Composable
internal fun CloneProgressDialog(control:CloneRunControl,cancel:()->Unit) {
    val state by produceState(control.snapshot(),control) {
        while(true) {
            value=control.snapshot()
            delay(150)
        }
    }
    val current=state.progress
    val phase=when(current.phase) {
        ProjectClonePhase.PREPARING -> "Preparing private project…"
        ProjectClonePhase.FETCHING -> "Fetching Git objects…"
        ProjectClonePhase.VALIDATING -> "Validating repository files…"
        ProjectClonePhase.CHECKOUT -> "Checking out selected branch…"
        ProjectClonePhase.INSPECTING -> "Inspecting imported source…"
        ProjectClonePhase.REVIEW -> "Waiting for import review…"
        ProjectClonePhase.PUBLISHING -> "Publishing verified project…"
    }
    AlertDialog(onDismissRequest={},title={Text("Clone project")},text={
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(if(state.stopping)"Stopping clone and cleaning the unpublished folder…" else phase,
                Modifier.testTag("clone-phase"))
            val done=current.completed
            val total=current.total
            if(!state.stopping&&done!=null&&total!=null) {
                // This is the current JGit operation's reported work, not
                // percentage of bytes or percentage of the entire clone.
                LinearProgressIndicator(progress={done.toFloat()/total.toFloat()},modifier=Modifier.fillMaxWidth())
                Text("$done / $total reported items (current step)",Modifier.testTag("clone-count"),
                    style=MaterialTheme.typography.bodySmall)
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if(!state.stopping && done!=null && current.phase==ProjectClonePhase.VALIDATING)
                    Text("$done files inspected",Modifier.testTag("clone-count"),style=MaterialTheme.typography.bodySmall)
            }
            Text("Elapsed " + state.elapsedSeconds + "s",style=MaterialTheme.typography.bodySmall)
            if(state.stopping) Note("Wait for the Git operation to stop. Your previous project is unchanged.")
        }
    },confirmButton={},dismissButton={
        TextButton({
            if(control.requestCancel())cancel()
        },enabled=state.canCancel,modifier=Modifier.testTag("clone-cancel")){Text("Cancel clone")}
    })
}
