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
}
