package com.astracode.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatOperationOwnerTest {
    @Test
    fun staleSendCannotReplaceStopTargetDuringPreparationOrCleanup() = runBlocking {
        val owner = ChatOperationOwner(Dispatchers.Unconfined)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val cleanupStarted = CompletableDeferred<Unit>()
        val finishCleanup = CompletableDeferred<Unit>()
        var started = 0
        var finished = 0
        val send: () -> Boolean = {
            owner.start(scope) {
                started++
                try {
                    // Preparation or a permission review has not installed
                    // a transport child yet: Stop must cancel this exact job.
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        cleanupStarted.complete(Unit)
                        finishCleanup.await()
                        finished++
                    }
                }
            }
        }
        try {
            assertTrue(send())
            assertEquals(1, started)
            assertFalse(send()) // stale second Send callback
            assertEquals(1, started)
            owner.cancel()
            withTimeout(5_000) { cleanupStarted.await() } // actual cancellation, not a boolean flag
            assertTrue(owner.isBusy)
            assertFalse(send()) // queued callback while receipts are settling
            finishCleanup.complete(Unit)
            withTimeout(5_000) { while (owner.isBusy) yield() }
            assertEquals(1, finished)
            assertFalse(owner.isBusy)
            assertTrue(owner.start(scope) { started++ })
            assertEquals(2, started)
            assertFalse(owner.isBusy)
        } finally {
            finishCleanup.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun handleIsInstalledBeforeImmediateExecutionAndProviderErrorsPropagate() {
        val owner = ChatOperationOwner(Dispatchers.Unconfined)
        var competingActionRan = false
        var reported: Throwable? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined +
            CoroutineExceptionHandler { _, error -> reported = error })
        val failure = IllegalStateException("synthetic provider failure")
        try {
            assertTrue(owner.start(scope) {
                // A callback from an old command/pair dialog while the
                // initial send is executing must not start another operation.
                assertFalse(owner.start(scope) { competingActionRan = true })
                throw failure
            })
            assertFalse(competingActionRan)
            assertSame(failure, reported)
            assertFalse(owner.isBusy)
            assertTrue(owner.start(scope) { competingActionRan = true })
            assertTrue(competingActionRan)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun compositionScopeCancellationStillCancelsOwnedOperation() {
        val owner = ChatOperationOwner(Dispatchers.Unconfined)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var finished = false
        try {
            assertTrue(owner.start(scope) {
                try { awaitCancellation() } finally { finished = true }
            })
            scope.cancel()
            assertTrue(finished)
            assertFalse(owner.isBusy)
        } finally {
            scope.cancel()
        }
    }
}
