package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class InterventionLedgerUiTest {
    @Test fun actualGateResolvesLiveReviewAndRetainsCancelledReviewWithoutItsBody() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = UUID.randomUUID().toString()
        val ledger = InterventionLedger(ProjectRecords(context,workspace),"Development")
        val gate = ToolGate(ledger)
        val approved = async(Dispatchers.Main) { gate.review("Review build","private review body","Allow") }
        withTimeout(10_000) { while (gate.pending == null) delay(10) }
        val live = ledger.list().single()
        assertFalse(live.interrupted)
        assertEquals("Review build",live.title)
        assertTrue(runCatching { ledger.dismiss(live.id) }.isFailure)
        gate.pending!!.decision.complete(true)
        assertTrue(approved.await())
        assertTrue(ledger.list().isEmpty())
        val pending = launch(Dispatchers.Main) { gate.review("Review source","not stored anywhere","Apply") }
        withTimeout(10_000) { while (gate.pending == null) delay(10) }
        pending.cancelAndJoin()
        val interrupted = ledger.list().single()
        assertTrue(interrupted.interrupted)
        assertEquals("Review source",interrupted.title)
        val saved = ProjectRecords(context,workspace).read("pending-interventions").values.joinToString()
        assertFalse(saved.contains("not stored anywhere"))
        assertTrue(InterventionLedger(ProjectRecords(context,workspace+"x"),"Chat").list().isEmpty())
        ledger.dismiss(interrupted.id)
        assertTrue(ledger.list().isEmpty())
    }
}
