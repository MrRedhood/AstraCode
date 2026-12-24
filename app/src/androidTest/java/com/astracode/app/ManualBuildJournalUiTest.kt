package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.launch

class ManualBuildJournalUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun localHistoryReopensEncryptedReceiptAndPreparesExactTaskWithoutExecuting() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id=UUID.randomUUID().toString()
        val records=ProjectRecords(context,id)
        val history=ManualBuildJournal(records)
        var loaded=""
        try{
            val run=history.begin(listOf(":app:testDebugUnitTest"),"a".repeat(64))
            history.finish(run,ManualBuildPhase.SUCCEEDED,231,0,0,"a".repeat(64),emptyList())
            val fresh=ManualBuildJournal(ProjectRecords(context,id))
            assertEquals(listOf(":app:testDebugUnitTest"),fresh.read().single().tasks)
            assertTrue(ManualBuildJournal(ProjectRecords(context,UUID.randomUUID().toString())).read().isEmpty())
            compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
                ManualBuildJournalPanel(fresh,0,false){loaded=it}
            }}}
            compose.onNodeWithTag("manual-build-journal-open").performClick()
            compose.waitUntil(10_000){compose.onAllNodesWithTag("manual-build-record-0").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Prepare tasks").performScrollTo().performClick()
            compose.runOnIdle{assertEquals(":app:testDebugUnitTest",loaded)}
            assertEquals(1,fresh.read().size)
            assertEquals(ManualBuildPhase.SUCCEEDED,fresh.read().single().phase)
        }finally{records.save("manual-gradle-receipts",emptyMap())}
    }

    @Test fun cancellationAfterDurableBeginDoesNotStrandRunningReceipt()=kotlinx.coroutines.runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val records=ProjectRecords(context,UUID.randomUUID().toString())
        val history=ManualBuildJournal(records)
        val retained=java.util.concurrent.atomic.AtomicReference<ManualBuildReceipt?>()
        val entered=kotlinx.coroutines.CompletableDeferred<Unit>()
        val release=java.util.concurrent.CountDownLatch(1)
        val owner=launch{
            try{
                history.beginRetaining(listOf("assembleDebug"),null){receipt->
                    retained.set(receipt)
                    entered.complete(Unit)
                    check(release.await(10,java.util.concurrent.TimeUnit.SECONDS))
                }
            }finally{
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable+kotlinx.coroutines.Dispatchers.IO){
                    retained.get()?.let{receipt->history.finish(receipt,ManualBuildPhase.CANCELLED,0,null,0,null,emptyList())}
                }
            }
        }
        try{
            kotlinx.coroutines.withTimeout(10_000){entered.await()}
            owner.cancel()
            release.countDown()
            owner.join()
            val row=history.read().single()
            assertEquals(ManualBuildPhase.CANCELLED,row.phase)
            history.remove(row.id)
            assertTrue(history.read().isEmpty())
        }finally{
            release.countDown()
            owner.cancel()
            owner.join()
            records.save("manual-gradle-receipts",emptyMap())
        }
    }

}
