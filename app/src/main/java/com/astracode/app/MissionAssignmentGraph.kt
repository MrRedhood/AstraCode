package com.astracode.app

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.LocalAppearance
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
            cleaned(assignment.specialistLabel).take(48),assignment.after.sorted(),wave,assignment.paths.size)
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

internal enum class MissionHandoffStage(val label: String) {
    Waiting("Waiting for source proposal"), Available("Prerequisite proposal available"),
    DependentValidated("Dependent proposal validated"),
}

internal data class MissionHandoff(val source: MissionGraphTask, val target: MissionGraphTask, val stage: MissionHandoffStage)

internal fun missionHandoffs(state: MissionState): List<MissionHandoff> =
    state.assignmentGraph.flatMap { target ->
        target.after.mapNotNull { prerequisite ->
            state.assignmentGraph.firstOrNull { it.ordinal == prerequisite - 1 }?.let { source ->
                val stage = when {
                    source.ordinal !in state.validatedWorkers -> MissionHandoffStage.Waiting
                    target.ordinal in state.validatedWorkers -> MissionHandoffStage.DependentValidated
                    else -> MissionHandoffStage.Available
                }
                MissionHandoff(source,target,stage)
            }
        }
    }

internal data class MissionAgentActivity(val expression: Expression, val label: String)

internal fun missionAgentActivity(state: MissionState, live: Boolean): MissionAgentActivity? {
    if (state.assignmentGraph.isEmpty()) return null
    val validated = state.assignmentGraph.count { it.ordinal in state.validatedWorkers }
    val all = state.assignmentGraph.size
    val current = state.assignmentGraph.count { task ->
        task.ordinal !in state.validatedWorkers && task.wave == state.wave &&
            task.after.all { (it - 1) in state.validatedWorkers }
    }
    val inWave = state.phase == MissionPhase.IMPLEMENT && current > 0
    return when {
        inWave && live -> MissionAgentActivity(Expression.Team, "$validated / $all proposals validated · current wave: $current")
        inWave -> MissionAgentActivity(Expression.Waiting, "$validated / $all proposals validated · waiting to resume")
        else -> MissionAgentActivity(Expression.Reading, "$validated / $all proposals validated · separate from build verification")
    }
}

@Composable
internal fun MissionAssignmentGraphPanel(
    state: MissionState, live: Boolean, workspaceUi: AstraWorkspaceOptions = AstraWorkspaceOptions(),
) {
    if (state.assignmentGraph.isEmpty()) return
    missionAgentActivity(state, live)?.let { activity ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (LocalAppearance.current.assistant) AstraBot(
                activity.expression, Modifier.size(35.dp), active = live && activity.expression == Expression.Team,
                accentColor = workspaceUi.mascotAccent.color, announce = false,
                accessory = workspaceUi.mascotAccessory,
                taskProgress=RobotProgress(state.assignmentGraph.count{it.ordinal in state.validatedWorkers},state.assignmentGraph.size),
            )
            Text(activity.label, style = MaterialTheme.typography.bodySmall)
        }
    }
    var open by remember(state.identity,state.pass) { mutableStateOf(false) }
    TextButton(onClick = { open = !open },modifier = Modifier.testTag("mission-dependency-graph")) {
        Text((if (open) "Hide" else "Show") + " task dependencies (" + state.assignmentGraph.size + ")")
    }
    if (open) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val handoffs = missionHandoffs(state)
        if (handoffs.isNotEmpty()) {
            Text("Worker handoffs",style = MaterialTheme.typography.titleSmall)
            handoffs.forEach { handoff ->
                key(handoff.source.ordinal,handoff.target.ordinal) {
                    Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.testTag("mission-handoff-${handoff.source.ordinal}-${handoff.target.ordinal}")) {
                        if (LocalAppearance.current.assistant) AstraBot(
                            if (handoff.stage == MissionHandoffStage.Waiting) Expression.Waiting else Expression.Team,
                            Modifier.size(29.dp),active = live && handoff.stage == MissionHandoffStage.Available,
                            accentColor = workspaceUi.mascotAccent.color,announce = false,accessory = workspaceUi.mascotAccessory)
                        Column {
                            Text("#${handoff.source.ordinal + 1} ${handoff.source.role} → #${handoff.target.ordinal + 1} ${handoff.target.role}",style = MaterialTheme.typography.labelMedium)
                            if (ValueAnimator.areAnimatorsEnabled()&&LocalAstraMotionAllowed.current) AnimatedContent(handoff.stage,label = "Mission prerequisite handoff") {
                                Text(it.label,style = MaterialTheme.typography.bodySmall)
                            } else Text(handoff.stage.label,style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Note("Handoffs describe validated proposals and prerequisites, not completed builds or unseen provider messages.")
        }
        if(state.handoffReceipts.isNotEmpty()) {
            Text("Validated message receipts",style=MaterialTheme.typography.titleSmall)
            state.handoffReceipts.forEach { row ->
                Note("#${row.from+1} → #${row.to+1} · ${row.changedFiles} changed files · ${row.excerptChars} excerpt characters"+
                    (if(row.truncated)" · excerpt truncated" else "")+(if(row.redacted)" · redacted" else "")+
                    " · SHA-256 "+row.digest.take(12))
            }
            Note("Recorded only after the recipient returned a validated proposal. Messages include eligible declared prerequisite excerpts; no receipt claims the recipient used them correctly or that code built.")
        }
        state.assignmentGraph.forEach { task ->
            val status=missionGraphStatus(task,state,live)
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                if(LocalAppearance.current.assistant && rememberBotExperience().visible) {
                    val accent=RobotAccent.entries[Math.floorMod(task.ordinal,RobotAccent.entries.size)]
                    val avatar=when(status){
                        "Validated proposal"->Expression.Reading
                        "Current wave"->Expression.Team
                        else->Expression.Waiting
                    }
                    AstraBot(avatar,Modifier.size(30.dp),active=avatar==Expression.Team,
                        accentColor=accent.color,announce=false)
                }
                Column {
                    Text("#" + (task.ordinal+1) + " · " + task.title,style = MaterialTheme.typography.labelLarge)
                    val dependencies = task.after.joinToString { "#$it" }.ifBlank { "none" }
                    Note(task.role + " · Wave " + (task.wave+1) + " · " + status +
                        "\nPrerequisites: " + dependencies + " · " + task.fileCount + " assigned files")
                }
            }
        }
    }
}
