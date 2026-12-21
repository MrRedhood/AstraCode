package com.astracode.app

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
