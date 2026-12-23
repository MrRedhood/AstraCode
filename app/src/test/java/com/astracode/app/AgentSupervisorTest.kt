package com.astracode.app

import kotlinx.coroutines.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

class AgentSupervisorTest {
    @Test fun independentWorkerCanValidateEvenWhenItsSiblingFails()=runBlocking {
        val failures=mutableListOf<Int>()
        val completed=mutableListOf<Int>()
        val results=superviseMissionWave(listOf(0,1,2),work={ item ->
            if(item==1)error("Invalid proposal")
            delay(15)
            completed+=item
            "proposal-$item"
        },onFailure={item,_->failures+=item})
        assertEquals(listOf(1),failures)
        assertEquals(setOf(0,2),completed.toSet())
        assertEquals(listOf("proposal-0",null,"proposal-2"),results.map { it.output })
        assertEquals("Invalid proposal",results[1].failure)
        assertNull(results[0].failure)
    }

    @Test fun cancellationDisconnectsBlockingProviderBeforeWaitingForReturn()=runBlocking {
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        val disconnected=AtomicBoolean(false)
        val task=launch {
            cancellableProviderRequest(cancel={disconnected.set(true);release.countDown()}) {
                entered.countDown()
                require(release.await(5,TimeUnit.SECONDS)) { "Test connection was not disconnected" }
                "late result"
            }
        }
        try {
            assertTrue(withContext(Dispatchers.IO) { entered.await(3,TimeUnit.SECONDS) })
            withTimeout(3000) { task.cancelAndJoin() }
            assertTrue(disconnected.get())
            assertTrue(task.isCancelled)
        } finally { release.countDown();task.cancel() }
    }

    @Test fun completedProviderResponseDoesNotTriggerDisconnect()=runBlocking {
        val disconnected=AtomicBoolean(false)
        assertEquals("complete",cancellableProviderRequest(cancel={disconnected.set(true)}){"complete"})
        assertFalse(disconnected.get())
    }
}
