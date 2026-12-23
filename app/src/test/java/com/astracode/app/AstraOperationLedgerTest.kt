package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class AstraOperationLedgerTest{
    @Test fun interruptionAndToolResultsAreNotInventedSuccess(){
        val row=AstraOperation("id",AstraSystem.RUNTIME,"TASK","Probe",AstraOperationPhase.STARTED,1)
        assertEquals(row,AstraOperation.decode(row.encode()))
        assertEquals(AstraOperationPhase.STARTED,auditRecoveredOperation(row,setOf("id")).phase)
        assertEquals(AstraOperationPhase.INTERRUPTED,auditRecoveredOperation(row,emptySet()).phase)
        assertEquals(AstraOperationPhase.BLOCKED,auditToolPhase(false,ToolOutcome("disabled",false)))
        assertEquals(AstraOperationPhase.DECLINED,auditToolPhase(true,null))
        assertEquals(AstraOperationPhase.FAILED,auditToolPhase(true,ToolOutcome("failure",false)))
        assertEquals(AstraOperationPhase.QUARANTINED,auditToolPhase(true,ToolOutcome("withheld",false,true)))
        assertEquals(AstraOperationPhase.COMPLETED,auditToolPhase(true,ToolOutcome("verified result",true)))
        assertEquals(AstraSystem.LAB,astraWorkbenchSystem("Devices"))
    }
}
