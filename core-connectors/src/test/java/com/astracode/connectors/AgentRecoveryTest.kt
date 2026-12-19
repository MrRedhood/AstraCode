package com.astracode.connectors

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.*

class AgentRecoveryTest {
    private val input = listOf(WorkspaceFileSnapshot("Main.kt", "old"))
    private val tasks = listOf(
        AiAgentTask("write", "Write", "Implement", inputPaths = listOf("Main.kt")),
        AiAgentTask("review", "Review", "Check", dependsOn = listOf("write")),
    )
    private val profile = AiAgentProfile(workers = listOf(
        AiWorker("Engineer", AiProvider.GROQ, "first"),
        AiWorker("Reviewer", AiProvider.MISTRAL, "second"),
    ))
    private val change = AiWorkspaceFileChange(AiChangeOperation.MODIFY, "Main.kt", "updated", "requested")
    private val output = AiWorkspaceProposal("done", listOf(change))

    private open inner class Backend : AgentBackend {
        val cancelled = AtomicBoolean(false)
        var plans = 0
        override fun isCancellationRequested() = cancelled.get()
        override fun plan(call: AgentCall, maximumTasks: Int): List<AiAgentTask> {
            plans++
            return tasks
        }
        override fun propose(call: AgentCall, allowedTools: Set<String>, maxToolRounds: Int): AiWorkspaceProposal {
            error("Unexpected provider call")
        }
    }

    private fun execute(backend: AgentBackend, checkpoint: AiAgentCheckpoint? = null,
        save: (AiAgentCheckpoint) -> Unit = {}) = AiAgentOrchestrator(backend).execute(
        AiProvider.GROQ, "lead", "", "Update", input, profile, enableReadOnlyTools = false,
        checkpoint = checkpoint, onCheckpoint = save,
    )

    @Test fun cancelRestoreAndReviewDoNotReplayFinishedWork() {
        var snapshot: AiAgentCheckpoint? = null
        val first = object : Backend() {
            override fun propose(call: AgentCall, allowedTools: Set<String>, maxToolRounds: Int): AiWorkspaceProposal {
                check(call.model == "first" && allowedTools.isEmpty())
                cancelled.set(true)
                return output
            }
        }
        val stopped = execute(first) { snapshot = it }
        assertEquals(1, first.plans)
        assertEquals(listOf(AiAgentTaskStatus.COMPLETED, AiAgentTaskStatus.CANCELLED), stopped.taskResults.map { it.status })
        val run = SavedAgentRun("thread", 1, "prompt", "objective", "team", "settings", "source", snapshot!!)
        val restored = SavedAgentRun.decode(run.encode())
        assertEquals(run, restored)
        val next = object : Backend() {
            override fun propose(call: AgentCall, allowedTools: Set<String>, maxToolRounds: Int): AiWorkspaceProposal {
                check(call.provider == AiProvider.MISTRAL && call.model == "second")
                check(call.files.single().content == "updated")
                return AiWorkspaceProposal("review", listOf(change.copy(content = "reviewed")))
            }
        }
        val resumed = execute(next, restored.checkpoint) { snapshot = it }
        assertTrue(resumed.succeeded)
        assertEquals(0, next.plans)
        assertTrue(snapshot!!.finished)
        assertEquals("reviewed", resumed.proposal.changes.single().content)
        val offline = Backend()
        assertEquals(resumed.proposal, execute(offline, snapshot).proposal)
        assertEquals(0, offline.plans)
        assertEquals("old", input.single().content)
    }

    @Test fun savesSuccessBeforeTheParallelSiblingFinishesAndRetriesOnlyFailure() {
        val saved = CountDownLatch(1)
        var snapshot: AiAgentCheckpoint? = null
        val backend = object : Backend() {
            override fun plan(call: AgentCall, maximumTasks: Int) =
                listOf(tasks.first(), tasks.last().copy(dependsOn = emptyList()))
            override fun propose(call: AgentCall, allowedTools: Set<String>, maxToolRounds: Int): AiWorkspaceProposal {
                if (call.model == "first") return output
                check(saved.await(5, TimeUnit.SECONDS)) { "Checkpoint waited for the sibling" }
                throw IOException("service offline")
            }
        }
        val partial = execute(backend) {
            snapshot = it
            if ("write" in it.completed) saved.countDown()
        }
        assertEquals("service offline", partial.taskResults.last().error)
        assertFalse(snapshot!!.finished)
        val retry = object : Backend() {
            override fun propose(call: AgentCall, allowedTools: Set<String>, maxToolRounds: Int): AiWorkspaceProposal {
                check(call.model == "second" && call.files.isEmpty())
                return AiWorkspaceProposal("ok", emptyList())
            }
        }
        assertTrue(execute(retry, snapshot).succeeded)
        assertEquals(0, retry.plans)
    }

    @Test fun rejectsStaleInputsAndInvalidCompletedSets() {
        val normalized = AiAgentTaskGraph.normalize(tasks)
        val checkpoint = AiAgentCheckpoint(normalized, mapOf("write" to output))
        val base = mapOf("Main.kt" to "old")
        val run = SavedAgentRun("a", 1L, "p", "objective", "model", "profile",
            SavedAgentRun.sources(input, base), checkpoint)
        run.verify("profile", SavedAgentRun.sources(input, base))
        assertFailsWith<IllegalArgumentException> { run.verify("new team", run.sources) }
        assertFailsWith<IllegalArgumentException> { run.verify("profile", SavedAgentRun.sources(input, mapOf("Main.kt" to "new"))) }
        assertFailsWith<IllegalArgumentException> {
            run.verify("profile", SavedAgentRun.sources(listOf(input.single().copy(content = "unsaved")), base))
        }
        assertFailsWith<IllegalArgumentException> { checkpoint.restore(normalized, input.map { it.copy(writeProtected = true) }) }
        for (id in listOf("unknown", "review")) {
            assertFailsWith<IllegalArgumentException> { checkpoint.copy(completed = mapOf(id to output)).restore(normalized, input) }
        }
    }
}
