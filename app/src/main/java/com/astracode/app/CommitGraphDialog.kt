package com.astracode.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.GitGraphChange
import com.astracode.connectors.GitGraphCommit
import com.astracode.connectors.WorkspaceGit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class CommitGraphRow(
    val commit: GitGraphCommit, val lane: Int, val entering: Set<Int>, val leaving: Set<Int>, val parentLanes: List<Int>,
)

internal fun layoutCommitGraph(commits: List<GitGraphCommit>): List<CommitGraphRow> {
    val lanes = mutableListOf<String?>()
    fun assign(id: String, preferred: Int? = null): Int {
        val existing = lanes.indexOf(id)
        if (existing >= 0) return existing
        val free = preferred?.takeIf { lanes.getOrNull(it) == null } ?: lanes.indexOf(null)
        if (free in lanes.indices) { lanes[free] = id; return free }
        lanes += id
        return lanes.lastIndex
    }
    return commits.map { node ->
        val entering = lanes.indices.filter { lanes[it] != null }.toSet()
        val slot = assign(node.id)
        lanes[slot] = null
        val parents = node.parents.mapIndexed { index, id -> assign(id, slot.takeIf { index == 0 }) }
        val leaving = lanes.indices.filter { lanes[it] != null }.toSet()
        CommitGraphRow(node,slot,entering,leaving,parents)
    }
}

@Composable
private fun CommitLane(row: CommitGraphRow, laneLimit: Int) {
    val laneColors = listOf(Color(0xFF6EBDB8),Color(0xFFB889FF),Color(0xFFEDB564),Color(0xFFEB839B))
    fun tint(lane: Int) = laneColors[lane % laneColors.size]
    Canvas(Modifier.width((laneLimit * 9 + 5).dp).fillMaxHeight()) {
        val interval = 9.dp.toPx()
        val stroke = 1.25.dp.toPx()
        fun x(i: Int) = (i + .5f) * interval
        val center = size.height * .5f
        (row.entering.intersect(row.leaving) - row.lane).filter { it < laneLimit }.forEach { lane ->
            drawLine(tint(lane),Offset(x(lane),0f),Offset(x(lane),size.height),stroke)
        }
        val lane = row.lane.coerceAtMost(laneLimit-1)
        if (row.lane in row.entering)
            drawLine(tint(lane),Offset(x(lane),0f),Offset(x(lane),center),stroke)
        row.parentLanes.filter { it < laneLimit }.forEach { parent ->
            drawLine(tint(parent),Offset(x(lane),center),Offset(x(parent),size.height),stroke)
        }
        drawCircle(tint(lane),3.dp.toPx(),Offset(x(lane),center))
    }
}

@Composable
internal fun CommitGraphDialog(git: WorkspaceGit, close: () -> Unit) {
    var loaded by remember(git) { mutableStateOf(false) }
    var rows by remember(git) { mutableStateOf(emptyList<CommitGraphRow>()) }
    var selected by remember(git) { mutableStateOf<GitGraphCommit?>(null) }
    var parent by remember(git) { mutableIntStateOf(0) }
    var changes by remember { mutableStateOf<List<GitGraphChange>?>(null) }
    var error by remember(git) { mutableStateOf("") }
    LaunchedEffect(git) {
        try { rows = withContext(Dispatchers.IO) { layoutCommitGraph(git.historyGraph()) } }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { error = "Could not read local commit history." }
        finally { loaded = true }
    }
    LaunchedEffect(git,selected,parent) {
        changes = null
        val commit = selected ?: return@LaunchedEffect
        try {
            changes = withContext(Dispatchers.IO) { git.historyChanges(commit.id,parent) }
            error = ""
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { error = "Could not read the selected commit changes." }
    }
    val choice = selected
    AlertDialog(onDismissRequest = close,title = { Text(if (choice == null) "Local commit graph" else "Commit ${choice.id.take(8)}") },text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (error.isNotBlank()) Note(error)
            if (choice == null) {
                Note("Up to 60 recent commits from HEAD and existing local branches. Nothing is fetched or changed.")
                if (!loaded) Note("Reading commit history…")
                if (loaded && rows.isEmpty() && error.isEmpty()) Note("No local commits yet.")
                val widest = rows.maxOfOrNull { maxOf(it.lane,it.leaving.maxOrNull() ?: 0) } ?: 0
                if (widest >= 8) Note("The drawing shows up to eight lanes. Select a commit to see its parents.")
                val laneLimit = (widest + 1).coerceIn(1,8)
                LazyColumn(Modifier.heightIn(max = 380.dp).fillMaxWidth()) {
                    items(rows,key = { it.commit.id }) { row ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).height(IntrinsicSize.Min)
                            .testTag("git-graph-" + row.commit.id.take(8))
                            .clickable { parent = 0; selected = row.commit },
                            verticalAlignment = Alignment.CenterVertically) {
                            CommitLane(row,laneLimit)
                            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                                Text(row.commit.title.ifBlank { "(No subject)" },style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,overflow = TextOverflow.Ellipsis)
                                Text(row.commit.id.take(8) + if (row.commit.head) " · HEAD" else "",
                                    style = MaterialTheme.typography.labelSmall)
                                if (row.commit.localBranches.isNotEmpty())
                                    Text(row.commit.localBranches.joinToString(", "),style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            } else {
                Text(choice.title,style = MaterialTheme.typography.titleSmall)
                if (choice.parents.size > 1) {
                    Text("Compare against parent ${parent+1}: ${choice.parents[parent].take(8)}")
                    TextButton(onClick = { parent = (parent+1)%choice.parents.size }) { Text("Next parent") }
                } else if (choice.parents.isNotEmpty()) Note("Compared with parent ${choice.parents[0].take(8)}")
                else Note("Initial commit")
                val files = changes
                if (files == null && error.isEmpty()) Note("Reading changed files…")
                if (files != null) {
                    if (files.isEmpty()) Note("No changed files for this parent.")
                    LazyColumn(Modifier.heightIn(max = 285.dp)) {
                        items(files) { item -> Text(item.operation + " · " + item.path,
                            style = MaterialTheme.typography.bodySmall,modifier = Modifier.padding(vertical = 4.dp)) }
                    }
                }
            }
        }
    },confirmButton = { TextButton(onClick = close) { Text("Close") } },dismissButton = {
        if (choice != null) TextButton(onClick = { selected = null; error = "" }) { Text("Back to graph") }
    })
}
