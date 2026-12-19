package com.astracode.connectors

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Only successful workers are reusable. Pending, failed and cancelled work is scheduled again on request. */
data class AiAgentCheckpoint(
    val tasks: List<AiAgentTask>,
    val completed: Map<String, AiWorkspaceProposal>,
) {
    val finished: Boolean get() = tasks.isNotEmpty() && completed.size == tasks.size

    internal fun restore(normalized: List<AiAgentTask>, files: List<WorkspaceFileSnapshot>): Map<String, AiAgentTaskResult> {
        require(tasks == normalized) { "The saved plan no longer matches its validated task graph." }
        val byId = tasks.associateBy { it.id }
        val protected = files.filter { it.writeProtected }.map { it.path }.toSet()
        return completed.mapValues { (id, proposal) ->
            val task = requireNotNull(byId[id]) { "Unknown saved worker" }
            require(task.dependsOn.all { it in completed }) { "Missing worker dependency" }
            require(proposal.changes.none { it.path in protected }) { "A protected file cannot be changed." }
            AiAgentTaskResult(task, AiAgentTaskStatus.COMPLETED, proposal)
        }
    }
}

/** A saved run never contains keys, raw workspace snapshots or automatic file-writing instructions. */
data class SavedAgentRun(
    val threadId: String,
    val messageId: Long,
    val prompt: String,
    val objective: String,
    val destination: String,
    val configuration: String,
    val sources: String,
    val checkpoint: AiAgentCheckpoint,
    val savedAt: Long = System.currentTimeMillis(),
    val reported: Boolean = false,
) {
    fun verify(settings: String, inputs: String) {
        require(configuration == settings) { "Team, model, skills or sharing settings changed. Restore them or start a new plan." }
        require(sources == inputs) { "Project files or drafts changed. Start a new plan to use the latest versions." }
    }

    internal fun encode(): String {
        val records = JSONArray()
        checkpoint.tasks.forEach { task ->
            val record = JSONObject().put("id", task.id).put("title", task.title).put("instructions", task.instructions)
                .put("dependencies", JSONArray(task.dependsOn)).put("inputs", JSONArray(task.inputPaths))
                .put("expected", task.expectedOutput)
            checkpoint.completed[task.id]?.let { proposal ->
                val changes = JSONArray()
                proposal.changes.forEach { change ->
                    changes.put(JSONObject().put("op", change.operation.wireValue).put("path", change.path)
                        .put("content", change.content).put("reason", change.reason))
                }
                record.put("proposal", JSONObject().put("summary", proposal.summary).put("changes", changes))
            }
            records.put(record)
        }
        return JSONObject().put("v", 1).put("thread", threadId).put("message", messageId)
            .put("prompt", prompt).put("objective", objective).put("destination", destination)
            .put("config", configuration).put("sources", sources).put("tasks", records)
            .put("time", savedAt).put("reported", reported).toString()
    }

    companion object {
        internal fun decode(encoded: String): SavedAgentRun {
            val root = JSONObject(encoded)
            require(root.getInt("v") == 1)
            val records = root.getJSONArray("tasks")
            require(records.length() in 1..4)
            val completed = linkedMapOf<String, AiWorkspaceProposal>()
            fun JSONArray.strings() = List(length()) { getString(it) }
            val tasks = List(records.length()) { i ->
                val item = records.getJSONObject(i)
                val id = item.getString("id")
                item.optJSONObject("proposal")?.let { proposal ->
                    val edits = proposal.getJSONArray("changes")
                    require(edits.length() <= 40)
                    completed[id] = AiWorkspaceProposal(proposal.getString("summary"), List(edits.length()) { j ->
                        val change = edits.getJSONObject(j)
                        AiWorkspaceFileChange(AiChangeOperation.fromWireValue(change.getString("op")),
                            change.getString("path"), change.getString("content"), change.getString("reason"))
                    })
                }
                AiAgentTask(id, item.getString("title"), item.getString("instructions"),
                    item.getJSONArray("dependencies").strings(), item.getJSONArray("inputs").strings(),
                    item.getString("expected"))
            }
            val checkpoint = AiAgentCheckpoint(tasks, completed)
            checkpoint.restore(AiAgentTaskGraph.normalize(tasks), emptyList())
            return SavedAgentRun(root.getString("thread"), root.getLong("message"), root.getString("prompt"),
                root.getString("objective"), root.getString("destination"), root.getString("config"),
                root.getString("sources"), checkpoint, root.getLong("time"), root.getBoolean("reported"))
        }

        /** Length-delimit every field. A changed draft, disk version or redaction state invalidates reuse. */
        fun fingerprint(fields: Sequence<String>): String {
            val sum = MessageDigest.getInstance("SHA-256")
            for (field in fields) {
                val bytes = field.toByteArray()
                sum.update(bytes.size.toString().toByteArray())
                sum.update(':'.code.toByte())
                sum.update(bytes)
            }
            return sum.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        }

        fun sources(files: List<WorkspaceFileSnapshot>, disk: Map<String, String>) = fingerprint(
            files.sortedBy { it.path }.asSequence().flatMap {
                sequenceOf(it.path, it.content, it.writeProtected.toString(), disk.getValue(it.path))
            },
        )
    }
}

/** Serialize each completion as it arrives, even when a sibling is still waiting for a provider. */
internal class AgentProgress(
    private val tasks: List<AiAgentTask>,
    initial: Map<String, AiWorkspaceProposal>,
    private val onSave: (AiAgentCheckpoint) -> Unit,
) {
    private val done = initial.toMutableMap()
    @Synchronized
    fun save(id: String? = null, result: AiWorkspaceProposal? = null) {
        if (id != null) done[id] = requireNotNull(result)
        onSave(AiAgentCheckpoint(tasks, done.toMap()))
    }
}
