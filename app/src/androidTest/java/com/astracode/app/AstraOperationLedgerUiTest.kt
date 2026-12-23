package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AstraOperationLedgerUiTest{
    @Test fun realEncryptedLedgerPersistsTaskAndToolOutcomesAcrossInstances()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val records=ProjectRecords(context,"audit-fixture-"+java.util.UUID.randomUUID())
        try{
            val first=AstraOperationLedger(records)
            val task=first.begin(AstraSystem.CLOUD,"TASK","Remote build")
            assertNotNull(task);assertEquals(AstraOperationPhase.STARTED,first.read().single().phase)
            val tool=first.begin(AstraSystem.CORE,"TOOL","Run in terminal")
            first.finish(tool,AstraOperationPhase.FAILED)
            first.finish(task,AstraOperationPhase.INTERRUPTED)
            val restored=AstraOperationLedger(records).read().associateBy{it.kind}
            assertEquals(AstraOperationPhase.FAILED,restored.getValue("TOOL").phase)
            assertEquals(AstraOperationPhase.INTERRUPTED,restored.getValue("TASK").phase)
            assertFalse(records.read("astra-operation-ledger-v1").values.joinToString().contains("remote command body"))
        }finally{records.save("astra-operation-ledger-v1",emptyMap())}
    }
}
