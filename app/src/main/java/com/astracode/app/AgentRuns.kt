package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiAgentAuditEntry
import com.astracode.connectors.AiAgentRunReport
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Small per-workspace journal. Keep states and tool names, never prompts, file paths or generated output. */
internal class AgentJournal(context: Context, private val workspace: String) {
    private val store = context.getSharedPreferences("workspace_agent_runs", Context.MODE_PRIVATE)
    private val id = UUID.randomUUID().toString()
    private val started = System.currentTimeMillis()
    private val actors = linkedMapOf<String, String>()
    private val timeline = mutableListOf<String>()
    private val liveActors=linkedMapOf<String,String>()
    private var finished = false

    fun read(): JSONArray = runCatching { JSONArray(store.getString(workspace, "[]") ?: "[]") }.getOrDefault(JSONArray())

    @Synchronized
    fun record(entry: AiAgentAuditEntry) {
        if (finished) return
        val actor = actors.getOrPut(entry.agentId) { if (actors.isEmpty()) "Planner" else "Agent " + actors.size }
        val name = entry.detail.substringBefore(' ')
        val tool = if (entry.action.startsWith("tool_") && name in
            com.astracode.connectors.AiToolRegistry.DEFAULT_TOOL_NAMES) " · " + name else ""
        liveActors[actor]=when(entry.action) {
            "planning","resuming"->"Planning"
            "planned"->"Plan ready"
            "queued"->"Queued"
            "started","tool_started","tool_finished"->"Running"
            "completed","restored"->"Proposal received"
            "failed","conflict","conflicted"->"Failed or conflicted"
            "blocked"->"Prerequisite not met"
            "cancelled"->"Interrupted"
            else->liveActors[actor] ?: "Activity recorded"
        }
        liveAgentRegistry.publish(id,workspace,"","Native agent run",liveActors.map { (label,state)->LiveAgentRow(label,state) },true)
        timeline += "$actor · " + entry.action.replace('_', ' ') + tool
        if (timeline.size > 40) timeline.removeAt(0)
        persist("Running")
    }

    @Synchronized
    fun finish(report: AiAgentRunReport?) {
        if (finished) return
        finished = true
        liveAgentRegistry.removeOwner(id)
        val status = when {
            report == null -> "Failed"
            report.taskResults.isEmpty() -> "Cancelled"
            else -> report.taskResults.groupingBy { it.status.name.lowercase() }.eachCount().entries
                .joinToString(" · ") { "${it.value} ${it.key}" }
        }
        persist(status)
    }

    private fun persist(status: String) {
        val record = JSONObject().put("id", id).put("time", started).put("status", status)
            .put("timeline", JSONArray(timeline))
        val previous = read()
        val updated = JSONArray().put(record)
        for (index in 0 until previous.length()) {
            val old = previous.optJSONObject(index) ?: continue
            if (old.optString("id") != id && updated.length() < 8) updated.put(old)
        }
        store.edit().putString(workspace, updated.toString()).apply()
    }

    fun clear() { liveAgentRegistry.removeOwner(id);store.edit().remove(workspace).apply() }
}

@Composable
internal fun AgentHistory(workspace: String) {
    val context = LocalContext.current
    val journal = remember(workspace) { AgentJournal(context, workspace) }
    var runs by remember(journal) { mutableStateOf(journal.read()) }
    if (runs.length() == 0) return
    var expanded by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(-1) }
    TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide run history" else "Recent agent runs") }
    if (expanded) {
        val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
        for (index in 0 until runs.length()) {
            val run = runs.optJSONObject(index) ?: continue
            val outcome = run.optString("status").let { if (it == "Running") "Interrupted" else it }
            ActionRow(outcome, date.format(Date(run.optLong("time"))), { active = if (active == index) -1 else index })
            if (active == index) {
                val events = run.optJSONArray("timeline") ?: continue
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (event in 0 until events.length()) Note(events.optString(event))
                }
            }
        }
        var confirm by remember { mutableStateOf(false) }
        TextButton({ confirm = true }) { Text("Clear run history") }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Clear agent history for this project?") },
            confirmButton = { TextButton({ journal.clear(); runs = JSONArray() }) { Text("Clear") } },
            dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
    }
}
