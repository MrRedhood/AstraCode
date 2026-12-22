package com.astracode.app

import org.json.JSONObject

/** Workers in one wave see the same immutable snapshot. Only the coordinator commits edits. */
internal fun assignmentWaves(tasks: List<Assignment>, parallel: Int): List<List<Assignment>> {
    require(parallel in 1..3)
    val remaining = tasks.indices.toMutableSet()
    val waves = mutableListOf<List<Assignment>>()
    while (remaining.isNotEmpty()) {
        val ready = remaining.filter { index ->
            tasks[index].after.all { it in 1..tasks.size && it - 1 !in remaining }
        }.take(parallel)
        require(ready.isNotEmpty()) { "Missing or circular agent dependency" }
        waves += ready.map { tasks[it] }
        remaining.removeAll(ready.toSet())
    }
    return waves
}

internal class TaskBudget(previousCommands: Int = 0, previousTokens: Long = 0L) {
    var commands = previousCommands
        private set
    var estimatedTokens = previousTokens
        private set
    fun command(limit: Int) {
        check(commands < limit) { "Command budget exhausted" }
        commands++
    }
    fun account(text: String, limit: Int) {
        estimatedTokens += (text.toByteArray().size + 3L) / 4
        check(estimatedTokens <= limit) { "Estimated text token budget exhausted" }
    }
}

/** A worker receives only snapshots of paths owned by its declared, transitive prerequisites. */
internal fun dependencyChanges(
    plan: List<Assignment>, assignment: Assignment, staged: List<Revision>,
): List<Revision> {
    val visited = mutableSetOf<Int>()
    fun visit(id: Int) {
        if (!visited.add(id)) return
        val parent = plan.getOrNull(id - 1) ?: error("Missing assignment dependency")
        parent.after.forEach(::visit)
    }
    assignment.after.forEach(::visit)
    val paths = visited.flatMap { plan[it - 1].paths }.toSet()
    return staged.filter { it.path in paths }
}

/** No storage access here: a worker can only produce a bounded overlay over its assigned snapshot. */
internal fun stageAssignment(
    assignment: Assignment, sources: Map<String, String>, proposed: JSONObject,
): List<Revision> {
    require(proposed.length() <= assignment.paths.size) { "Too many proposed files" }
    var bytes = 0
    return proposed.keys().asSequence().map { path ->
        require(path in assignment.paths) { "Unexpected path $path" }
        val text = proposed.get(path) as? String ?: error("Expected source text for $path")
        require(text.length <= 65_536 && text.isNotBlank() && "[REDACTED" !in text) {
            "Invalid or oversized source for $path"
        }
        val size = text.toByteArray(Charsets.UTF_8).size
        bytes += size
        require(size <= 65_536 && bytes <= 196_608) { "Assignment output exceeds its byte limit" }
        Revision(path, sources[path], text)
    }.filter { it.before != it.after }.toList()
}

/** A saved partial worker may belong only to completed waves or the one currently in flight. */
internal fun validateMissionWorkerCheckpoint(
    assignments: List<Assignment>, waves: List<List<Assignment>>, doneWaves: Int, extraWorkers: Set<Int>,
): Set<Int> {
    require(doneWaves in 0..waves.size)
    fun ordinals(parts: List<Assignment>): Set<Int> = parts.map { assignments.indexOf(it) }.toSet().also {
        require(it.all { index -> index in assignments.indices })
    }
    val finished = ordinals(waves.take(doneWaves).flatten())
    val inFlight = ordinals(waves.getOrNull(doneWaves).orEmpty())
    require(extraWorkers.all { it in finished || it in inFlight }) { "Invalid saved agent checkpoint. Start a new mission." }
    return finished + extraWorkers
}
