package com.astracode.app

import com.astracode.connectors.AiRequestCancelledException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ChatTransportChildTest {
    @Test fun actualStoppedChildCallbackCancelsButOwningUiCanSaveReceipts()=runBlocking{
        val registered=CompletableDeferred<Job>()
        val entered=CompletableDeferred<Unit>()
        val release=CountDownLatch(1)
        val stopped=AtomicBoolean()
        val callbackCancelled=AtomicBoolean()
        val ownerActive=AtomicBoolean()
        val saved=AtomicBoolean()
        val owner=async{
            val error=runCatching{
                awaitChatTransportChild(register={registered.complete(it)},stopped={stopped.get()}){
                    entered.complete(Unit)
                    check(release.await(5,TimeUnit.SECONDS))
                    try{ensureActive()}catch(cancelled:CancellationException){
                        callbackCancelled.set(true)
                        throw cancelled
                    }
                    "Not a completed reply"
                }
            }.exceptionOrNull()
            ownerActive.set(currentCoroutineContext().isActive)
            if(error is AiRequestCancelledException)saved.set(true)
            error
        }
        try{
            withTimeout(5_000){entered.await()}
            stopped.set(true)
            withTimeout(5_000){registered.await()}.cancel()
        }finally{release.countDown()}
        val failure=withTimeout(5_000){owner.await()}
        assertTrue(failure is AiRequestCancelledException)
        assertTrue(callbackCancelled.get())
        assertTrue(ownerActive.get())
        assertTrue(saved.get())
        assertFalse(owner.isCancelled)
    }

    @Test fun lifecycleCancellationStillCancelsStructuredProducerAndOwner()=runBlocking{
        val registered=CompletableDeferred<Job>()
        val entered=CompletableDeferred<Unit>()
        val sawCancellation=AtomicBoolean()
        val owner=launch{
            try{
                awaitChatTransportChild(register={registered.complete(it)},stopped={false}){
                    entered.complete(Unit)
                    awaitCancellation()
                }
            }catch(cancelled:CancellationException){
                sawCancellation.set(true)
                throw cancelled
            }
        }
        withTimeout(5_000){entered.await()}
        withTimeout(5_000){owner.cancelAndJoin()}
        assertTrue(owner.isCancelled)
        assertTrue(registered.await().isCancelled)
        assertTrue(sawCancellation.get())
    }

    @Test fun providerFailureLeavesOwnerActiveAndDoesNotInventAReply()=runBlocking{
        val failure=IOException("fixture provider failure")
        val observed=runCatching{
            awaitChatTransportChild<String>(register={},stopped={false}){throw failure}
        }.exceptionOrNull()
        assertSame(failure,observed)
        assertTrue(currentCoroutineContext().isActive)
    }

    @Test fun stoppedOperationDoesNotLaunchAnotherProviderCall()=runBlocking{
        var registered=false
        var invoked=false
        val error=runCatching{
            awaitChatTransportChild(register={registered=true},stopped={true}){invoked=true;"unexpected"}
        }.exceptionOrNull()
        assertTrue(error is AiRequestCancelledException)
        assertFalse(registered)
        assertFalse(invoked)
    }
}
