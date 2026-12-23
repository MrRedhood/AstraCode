package com.astracode.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class WorkflowGraphPosition(val step: Int, val column: Int, val row: Int)

internal fun workflowGraphPositions(nodes: List<FlowNode>): List<WorkflowGraphPosition> {
    val safe = validateWorkflow(nodes)
    val placed = mutableListOf<WorkflowGraphPosition>()
    for ((index, node) in safe.withIndex()) {
        val depth = node.after.maxOfOrNull { placed[it - 1].column + 1 } ?: 0
        placed += WorkflowGraphPosition(index + 1, depth, placed.count { it.column == depth })
    }
    return placed
}

internal fun editWorkflowPrerequisites(nodes: List<FlowNode>, step: Int, next: Set<Int>): List<FlowNode> {
    require(step in 1..nodes.size)
    return validateWorkflow(nodes.mapIndexed { index, node -> if (index + 1 == step) node.copy(after = next) else node })
}

@Composable
internal fun WorkflowGraphDesigner(nodes: List<FlowNode>, editable: Boolean, triggerLabel:String="Manual start", change: (List<FlowNode>) -> Unit) {
    if (nodes.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    var selected by remember(nodes.map { it.agent }) { mutableIntStateOf(1) }
    TextButton({ open = !open }) { Text(if (open) "Close workflow graph" else "Open workflow graph") }
    if (!open) return
    val placement = remember(nodes) { workflowGraphPositions(nodes) }
    val columns = 1 + placement.maxOf { it.column }
    val rows = 1 + placement.maxOf { it.row }
    val line = MaterialTheme.colorScheme.primary
    val highlighted = MaterialTheme.colorScheme.tertiary
    Surface(shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.secondaryContainer,modifier=Modifier.fillMaxWidth().testTag("workflow-trigger-node")) {
        Text(triggerLabel+" → "+nodes.mapIndexedNotNull{index,node->if(node.after.isEmpty())"Step "+(index+1) else null}.joinToString()+". Arrows require preceding steps to pass.",Modifier.padding(8.dp),style=MaterialTheme.typography.bodySmall)
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Box(Modifier.width((columns * 162).dp).height((rows * 74 + 4).dp).testTag("workflow-dependency-graph")) {
            Canvas(Modifier.matchParentSize()) {
                for ((target, node) in nodes.withIndex()) {
                    val t = placement[target]
                    for (parent in node.after) {
                        val p = placement[parent - 1]
                        val from = Offset((p.column * 162 + 135).dp.toPx(), (p.row * 74 + 36).dp.toPx())
                        val to = Offset((t.column * 162 + 3).dp.toPx(), (t.row * 74 + 36).dp.toPx())
                        val n = (from.x + to.x) / 2
                        val connector = Path().apply {
                            moveTo(from.x, from.y)
                            cubicTo(n, from.y, n, to.y, to.x, to.y)
                        }
                        val color = if (t.step == selected) highlighted else line
                        drawPath(connector, color, style = Stroke(1.5.dp.toPx()))
                        drawLine(color, to, to - Offset(5.dp.toPx(), 4.dp.toPx()), 1.5.dp.toPx())
                        drawLine(color, to, to - Offset(5.dp.toPx(), -4.dp.toPx()), 1.5.dp.toPx())
                    }
                }
            }
            placement.forEach { item ->
                val node = nodes[item.step - 1]
                Surface(
                    onClick = { selected = item.step },
                    modifier = Modifier.offset((item.column * 162 + 4).dp, (item.row * 74 + 8).dp)
                        .width(132.dp).height(56.dp).testTag("workflow-graph-node-" + item.step),
                    color = if (selected == item.step) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("Step ${item.step} · ${node.agent}", Modifier.padding(6.dp),
                        style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    val step = selected.coerceIn(1, nodes.size)
    val current = nodes[step - 1]
    Text("Step $step prerequisites", style = MaterialTheme.typography.titleSmall)
    if (step == 1) Text("Starts from "+triggerLabel.lowercase()+".", style = MaterialTheme.typography.bodySmall)
    else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (parent in 1 until step) {
            FilterChip(
                selected = parent in current.after,
                onClick = {
                    val next = if (parent in current.after) current.after - parent else current.after + parent
                    change(editWorkflowPrerequisites(nodes, step, next))
                },
                label = { Text("After step $parent") },
                enabled = editable,
            )
        }
    }
}
