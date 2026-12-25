package com.astracode.app

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * One owner for chat sends, local command reviews and paired tests. Access on
 * the main dispatcher, like the screen's other operation state.
 */
internal class ChatOperationOwner(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private var active: Job? = null

    // A cancelled job is still busy while its finally/receipt/media cleanup
    // runs. Do not let a new operation replace that job before it completes.
    val isBusy: Boolean get() = active?.isCompleted == false

    fun start(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit): Boolean {
        if (isBusy) return false
        // Main.immediate can execute the coroutine before launch returns.
        // Install its handle first so even a reentrant callback cannot replace
        // it with a finished no-op and orphan the actual Stop target.
        val job = scope.launch(dispatcher, start = CoroutineStart.LAZY, block = block)
        active = job
        return job.start()
    }

    fun cancel() {
        active?.cancel()
    }
}
