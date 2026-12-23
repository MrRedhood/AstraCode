package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.util.UUID

internal enum class DashboardPhase(val title: String) {
    Queued("Queued"), Waiting("Waiting for approval"), Running("Running"), Passed("Passed"),
    Failed("Failed"), Declined("Declined"), Blocked("Prerequisite not met"), Interrupted("Interrupted"),
}

internal data class DashboardStep(val label: String, val phase: DashboardPhase)

internal class WorkspaceAgentLedger(private val workspace:String="",private val registry:LiveAgentRegistry=liveAgentRegistry,
    private val directory:()->String={""}) {
    private val owner=UUID.randomUUID().toString()
    private var missionState:MissionState?=null
    private val beganAssignments=mutableSetOf<Int>()
    private val failedAssignments=mutableSetOf<Int>()
    private fun publish(lane:String,rows:List<LiveAgentRow>,active:Boolean) {
        if(workspace.isNotBlank())registry.publish(owner,workspace,runCatching(directory).getOrDefault(""),lane,rows,active)
    }
    private fun publishSteps(lane:String,steps:List<DashboardStep>,comparison:Boolean=false) {
        val active=steps.any { it.phase in setOf(DashboardPhase.Queued,DashboardPhase.Waiting,DashboardPhase.Running) }
        publish(lane,steps.map{LiveAgentRow(it.label,if(comparison && it.phase==DashboardPhase.Passed)"Reply received" else it.phase.title)},active)
    }
    var workflow by mutableStateOf<List<DashboardStep>>(emptyList())
        private set
    var comparison by mutableStateOf<List<DashboardStep>>(emptyList())
        private set

    fun startWorkflow(labels: List<String>) {
        workflow = labels.take(16).map { DashboardStep(it, DashboardPhase.Queued) }
        publishSteps("Workflow",workflow)
    }

    fun workflowPhase(index: Int, phase: DashboardPhase) {
        if (index in workflow.indices) workflow = workflow.mapIndexed { i, old -> if (i == index) old.copy(phase = phase) else old }
        publishSteps("Workflow",workflow)
    }

    fun finishWorkflow() { workflow = workflow.finishPending();publishSteps("Workflow",workflow) }

    fun comparisonProgress(values: List<ComparisonAgentProgress>) {
        comparison = values.take(4).map { value ->
            val phase = when (value.stage) {
                ComparisonAgentStage.Queued -> DashboardPhase.Queued
                ComparisonAgentStage.Assigned -> DashboardPhase.Running
                ComparisonAgentStage.Replied -> DashboardPhase.Passed
                ComparisonAgentStage.Failed -> DashboardPhase.Failed
            }
            DashboardStep(value.role, phase)
        }
        publishSteps("Chat comparison",comparison,true)
    }

    fun finishComparison() { comparison = comparison.finishPending();publishSteps("Chat comparison",comparison,true) }

    fun missionProgress(state:MissionState,live:Boolean) {
        if(missionState?.pass!=state.pass || state.assignmentGraph.isEmpty() || state.phase!=MissionPhase.IMPLEMENT) { beganAssignments.clear();failedAssignments.clear() }
        beganAssignments.removeAll(state.validatedWorkers)
        failedAssignments.removeAll(state.validatedWorkers)
        missionState=state
        publishMission(live)
    }
    fun missionAssignmentStarted(ordinal:Int) {
        beganAssignments+=ordinal
        failedAssignments.remove(ordinal)
        publishMission(true)
    }
    fun missionAssignmentFailed(ordinal:Int) { beganAssignments.remove(ordinal);failedAssignments+=ordinal;publishMission(true) }
    fun finishMission() { beganAssignments.clear();failedAssignments.clear();missionState=null;publish("Mission",emptyList(),false) }
    private fun publishMission(live:Boolean) {
        val state=missionState
        if(state==null || !live || !state.running || state.phase==MissionPhase.DONE) { publish("Mission",emptyList(),false);return }
        val rows=listOf(LiveAgentRow("Mission phase",state.phase.title))+state.assignmentGraph.map { task ->
            val status=when {
                task.ordinal in failedAssignments -> "Failed · review before retry"
                task.ordinal in beganAssignments && task.ordinal !in state.validatedWorkers -> "Preparing or running assignment"
                else -> missionGraphStatus(task,state,true)
            }
            LiveAgentRow(task.role,status)
        }
        publish("Mission",rows,true)
    }

    private fun List<DashboardStep>.finishPending() = map {
        if (it.phase in setOf(DashboardPhase.Queued, DashboardPhase.Waiting, DashboardPhase.Running))
            it.copy(phase = DashboardPhase.Interrupted) else it
    }
}

@Composable
internal fun WorkspaceAgentDashboard(run: DevelopmentRun) {
    val ledger = run.agentLedger
    Column(Modifier.fillMaxWidth().testTag("workspace-agent-activity"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AllActiveAgents(run.workspace)
        SectionHeading("Workspace agent activity")
        Note("Current workspace detail. Displays recent actual handoffs without rerunning tools or making a model request.")
        if (ledger.workflow.isEmpty() && ledger.comparison.isEmpty() && run.mission?.assignmentGraph.isNullOrEmpty()) {
            Note("No workspace agent activity recorded yet.")
        }
        if (ledger.comparison.isNotEmpty()) {
            Text("Chat model comparison", style = MaterialTheme.typography.titleSmall)
            ledger.comparison.forEach { step ->
                val status = if (step.phase == DashboardPhase.Passed) "Reply received" else step.phase.title
                Note(step.label + " · " + status)
            }
        }
        if (run.gate.pending != null) Note("An agent operation is waiting for your approval.")
        if (ledger.workflow.isNotEmpty()) {
            Text("Agent workflow", style = MaterialTheme.typography.titleSmall)
            ledger.workflow.forEachIndexed { index, step ->
                Note("${index + 1} · ${step.label} · ${step.phase.title}")
            }
        }
        run.mission?.let { state ->
            if (state.assignmentGraph.isNotEmpty()) {
                Text("Development mission", style = MaterialTheme.typography.titleSmall)
                state.assignmentGraph.forEach { task ->
                    Note(task.role + " · " + missionGraphStatus(task, state, run.missionRunning))
                }
            }
        }
    }
}

@Composable
private fun AllActiveAgents(workspace:String) {
    val snapshot by liveAgentRegistry.state.collectAsState()
    SectionHeading("All active workspace agents")
    Note("Process-local activity across open projects: app-managed missions, workflows, chat comparisons and native agent journal activity. No raw prompts or output; no remote/CLI monitor. Closed or finished tasks are not shown here.")
    if(snapshot.activities.isEmpty())Note("No app-managed agent runs currently active.")
    val id=liveWorkspaceId(workspace)
    snapshot.activities.forEach { activity ->
        Text((if(activity.workspaceId==id)"This workspace" else activity.projectLabel+" · "+activity.workspaceId.take(8))+" · "+activity.lane,
            style=MaterialTheme.typography.titleSmall)
        activity.rows.forEach { row -> Note(row.label+" · "+row.status) }
    }
    if(snapshot.overflow)Note("More active activity than can be displayed. Current workspace details remain below.")
}
