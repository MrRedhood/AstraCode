package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal enum class DashboardPhase(val title: String) {
    Queued("Queued"), Waiting("Waiting for approval"), Running("Running"), Passed("Passed"),
    Failed("Failed"), Declined("Declined"), Blocked("Prerequisite not met"), Interrupted("Interrupted"),
}

internal data class DashboardStep(val label: String, val phase: DashboardPhase)

internal class WorkspaceAgentLedger {
    var workflow by mutableStateOf<List<DashboardStep>>(emptyList())
        private set
    var comparison by mutableStateOf<List<DashboardStep>>(emptyList())
        private set

    fun startWorkflow(labels: List<String>) {
        workflow = labels.take(16).map { DashboardStep(it, DashboardPhase.Queued) }
    }

    fun workflowPhase(index: Int, phase: DashboardPhase) {
        if (index in workflow.indices) workflow = workflow.mapIndexed { i, old -> if (i == index) old.copy(phase = phase) else old }
    }

    fun finishWorkflow() { workflow = workflow.finishPending() }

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
    }

    fun finishComparison() { comparison = comparison.finishPending() }

    private fun List<DashboardStep>.finishPending() = map {
        if (it.phase in setOf(DashboardPhase.Queued, DashboardPhase.Waiting, DashboardPhase.Running))
            it.copy(phase = DashboardPhase.Interrupted) else it
    }
}

@Composable
internal fun WorkspaceAgentDashboard(run: DevelopmentRun) {
    val ledger = run.agentLedger
    Column(Modifier.fillMaxWidth().testTag("workspace-agent-activity"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeading("Workspace agent activity")
        Note("Current workspace only. Displays recent actual handoffs without rerunning tools or making a model request.")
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
