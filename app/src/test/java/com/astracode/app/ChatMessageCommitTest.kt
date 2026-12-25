package com.astracode.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class ChatMessageCommitTest {
    @Test fun cancelledBeforeCommitNeverStartsTheLocalWrite()=runBlocking {
        val writes=AtomicInteger()
        val publications=AtomicInteger()
        val request=launch {
            cancel()
            commitChatMessage<Int>(persist={writes.incrementAndGet()},publish={publications.incrementAndGet()})
        }
        request.join()
        assertTrue(request.isCancelled)
        assertEquals(0,writes.get())
        assertEquals(0,publications.get())
    }

    @Test fun stopDuringPersistenceCannotLoseOrDuplicateTheCommittedRecord()=runBlocking {
        val entered=CompletableDeferred<Unit>()
        val unblock=CompletableDeferred<Unit>()
        val writes=AtomicInteger()
        val publications=mutableListOf<Int>()
        val caller=Thread.currentThread()
        val request=launch {
            commitChatMessage<Int>(persist={
                entered.complete(Unit)
                unblock.await()
                writes.incrementAndGet()
            },publish={saved->
                assertSame(caller,Thread.currentThread())
                publications.add(saved)
            })
        }
        try{
            withTimeout(5_000){entered.await()}
            request.cancel()
            assertTrue(publications.isEmpty())
        }finally{unblock.complete(Unit)}
        withTimeout(5_000){request.join()}
        assertTrue(request.isCancelled)
        assertEquals(1,writes.get())
        assertEquals(listOf(1),publications)
    }

    @Test fun failedLocalTransactionDoesNotPublishAnAnswer()=runBlocking {
        var published=false
        val failure=runCatching{
            commitChatMessage<String>(persist={throw IOException("disk write failed")},publish={published=true})
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(published)
    }
}
