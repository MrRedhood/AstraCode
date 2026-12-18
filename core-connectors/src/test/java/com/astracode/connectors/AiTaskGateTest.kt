package com.astracode.connectors

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiTaskGateTest {
    @Test fun pausedQueueCanResumeOrCancelWithoutStartingNewTasks() {
        val gate = AiTaskGate()
        val executor = Executors.newSingleThreadExecutor()
        try {
            for (cancel in listOf(false, true)) {
                val entered = CountDownLatch(1)
                val cancelled = AtomicBoolean(false)
                gate.setPaused(true)
                val result = executor.submit<Boolean> {
                    gate.awaitReady { entered.countDown(); cancelled.get() }
                }
                assertTrue(entered.await(3, TimeUnit.SECONDS))
                assertFalse(result.isDone)
                if (cancel) cancelled.set(true) else gate.setPaused(false)
                assertTrue(result.get(3, TimeUnit.SECONDS) == !cancel)
            }
        } finally {
            executor.shutdownNow()
        }
    }
}
