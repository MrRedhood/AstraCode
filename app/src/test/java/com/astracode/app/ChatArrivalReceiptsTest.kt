package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.AiTokenUsage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ChatArrivalReceiptsTest {
    @Test fun cancellationBeforeUiCollectionKeepsActualQueuedResultsAndUsage()=runBlocking{
        val ledger=ChatArrivalReceipts(AiTokenUsage(inputTokens=10,outputTokens=2))
        val channel=Channel<ChatStreamArrival>(64)
        val collectorWaiting=CompletableDeferred<Unit>()
        val permitUiCollection=CompletableDeferred<Unit>()
        val displayed=mutableListOf<String>()
        val collector=launch{
            collectorWaiting.complete(Unit)
            permitUiCollection.await()
            collectChatReply(channel,onText={error("Cancelled UI must not show text")},onEvent={arrival->
                ledger.claim(arrival)?.let{displayed.add(it.detail)}
            })
        }
        withTimeout(5_000){collectorWaiting.await()}
        // These are actual producer callbacks, queued successfully before Stop.
        val read=ledger.observe(AiStreamEvent.ToolFinished("read_workspace_file",true,"One.kt",12))
        val failed=ledger.observe(AiStreamEvent.ToolFinished("read_workspace_file",false,"Missing.kt",18))
        assertTrue(channel.trySend(read).isSuccess)
        assertTrue(channel.trySend(ledger.observe(AiStreamEvent.ToolStarted("next_tool"))).isSuccess)
        assertTrue(channel.trySend(failed).isSuccess)
        assertTrue(channel.trySend(ledger.observe(AiStreamEvent.TextDelta("Discarded partial text"))).isSuccess)
        assertTrue(channel.trySend(ledger.observe(AiStreamEvent.Usage(AiTokenUsage(inputTokens=7,outputTokens=3)))).isSuccess)
        collector.cancelAndJoin()
        channel.cancel()

        // No delivery to the UI collector took place, even though the producer
        // had observed results. Only real completed action receipts survive.
        assertTrue(displayed.isEmpty())
        val retained=ledger.drain()
        assertEquals(listOf("One.kt","Missing.kt"),retained.map{it.detail})
        assertEquals(listOf(true,false),retained.map{it.succeeded})
        assertEquals(17L,ledger.totalUsage()?.inputTokens)
        assertEquals(5L,ledger.totalUsage()?.outputTokens)
        assertEquals(7L,ledger.lastReportedUsage()?.inputTokens)
        assertNull(ledger.claim(read))
        assertNull(ledger.claim(failed))
        assertTrue(ledger.drain().isEmpty())
    }

    @Test fun receiptsClaimedByLiveUiAreNotRepeatedAndEqualCallbacksRemainDistinct(){
        val ledger=ChatArrivalReceipts()
        val event=AiStreamEvent.ToolFinished("read_workspace_file",true,"Repeated.kt",4)
        val first=ledger.observe(event)
        val second=ledger.observe(event)
        val visible=ledger.claim(first)
        assertNotNull(visible)
        assertNull(ledger.claim(first))
        ledger.observe(AiStreamEvent.Status("Private scratchpad",publicSummary=false))
        ledger.observe(AiStreamEvent.ToolStarted("Not completed"))
        val final=ledger.drain()
        assertEquals(listOf(visible),final)
        assertEquals(ActivityKind.READ,final.single().kind)
        assertNull(ledger.claim(second))
        assertTrue(ledger.drain().isEmpty())
    }

    @Test fun callbackUsageDuringCancellationIsMergedExactlyOnceAndActionBacklogIsBounded(){
        val prior=AiTokenUsage(inputTokens=11,outputTokens=6)
        val ledger=ChatArrivalReceipts(prior)
        repeat(105){index->ledger.observe(AiStreamEvent.Status("Summary $index",publicSummary=true))}
        ledger.observe(AiStreamEvent.ToolFinished("read_workspace_file",true,"Observed.kt",8))
        ledger.observe(AiStreamEvent.Usage(AiTokenUsage(inputTokens=2,outputTokens=1)))
        val latest=AiTokenUsage(inputTokens=3,outputTokens=4)
        ledger.observe(AiStreamEvent.Usage(latest))
        // The final aggregate replaces the live display snapshot; it is not
        // added to it. Re-reading/draining the ledger cannot add usage again.
        val first=ledger.totalUsage()
        val pending=ledger.drain()
        assertEquals(100,pending.size)
        assertEquals("Observed.kt",pending.last().detail)
        assertEquals(16L,first?.inputTokens)
        assertEquals(11L,first?.outputTokens)
        assertEquals(first,ledger.totalUsage())
        assertEquals(latest,ledger.lastReportedUsage())
        assertTrue(ledger.drain().isEmpty())
    }
}
