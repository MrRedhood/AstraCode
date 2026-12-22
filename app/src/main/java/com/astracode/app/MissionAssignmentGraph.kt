package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

internal data class MissionGraphTask(
    val ordinal: Int, val title: String, val role: String, val after: List<Int>, val wave: Int, val fileCount: Int,
)

internal fun missionAssignmentGraph(assignments: List<Assignment>, waves: List<List<Assignment>>): List<MissionGraphTask> =
    assignments.mapIndexed { index, assignment ->
        val wave = waves.indexOfFirst { assignment in it }
        check(wave >= 0)
        MissionGraphTask(index,cleaned(assignment.task).filterNot(Char::isISOControl).take(160),
            cleaned(assignment.role).take(48),assignment.after.sorted(),wave,assignment.paths.size)
    }

internal fun encodeMissionGraph(tasks: List<MissionGraphTask>): String = JSONArray().apply {
    tasks.take(4).forEach { t ->
        put(JSONObject().put("ordinal",t.ordinal).put("title",t.title).put("role",t.role)
            .put("after",JSONArray(t.after)).put("wave",t.wave).put("files",t.fileCount))
    }
}.toString()

internal fun decodeMissionGraph(encoded: String?): List<MissionGraphTask> {
    if (encoded.isNullOrBlank() || encoded.length > 4096) return emptyList()
    val data = JSONArray(encoded)
    require(data.length() <= 4)
    return List(data.length()) { i ->
        val node = data.getJSONObject(i)
        val after = node.getJSONArray("after")
        require(after.length() <= 4)
        val ordinal = node.getInt("ordinal")
        require(ordinal == i)
        MissionGraphTask(ordinal,cleaned(node.getString("title")).take(160),cleaned(node.getString("role")).take(48),
            List(after.length()) { after.getInt(it).also { previous -> require(previous in 1..data.length()) } },
            node.getInt("wave").also { require(it in 0..3) },
            node.getInt("files").also { require(it in 1..8) })
    }
}

internal fun missionGraphStatus(task: MissionGraphTask, state: MissionState, live: Boolean): String = when {
    task.ordinal in state.validatedWorkers -> "Validated proposal"
    task.after.any { (it - 1) !in state.validatedWorkers } -> "Waiting for prerequisites"
    task.wave == state.wave && state.phase == MissionPhase.IMPLEMENT ->
        if (live) "Current wave" else "Ready to resume"
    else -> "Queued"
}

@Composable
internal fun MissionAssignmentGraphPanel(state: MissionState, live: Boolean) {
    if (state.assignmentGraph.isEmpty()) return
    var open by remember(state.identity,state.pass) { mutableStateOf(false) }
    TextButton(onClick = { open = !open },modifier = Modifier.testTag("mission-dependency-graph")) {
        Text((if (open) "Hide" else "Show") + " task dependencies (" + state.assignmentGraph.size + ")")
    }
    if (open) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        state.assignmentGraph.forEach { task ->
            Text("#" + (task.ordinal+1) + " · " + task.title,style = MaterialTheme.typography.labelLarge)
            val dependencies = task.after.joinToString { "#$it" }.ifBlank { "none" }
            Note(task.role + " · Wave " + (task.wave+1) + " · " + missionGraphStatus(task,state,live) +
                "\nPrerequisites: " + dependencies + " · " + task.fileCount + " assigned files")
        }
    }
}
