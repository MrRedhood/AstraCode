package com.astracode.app

import com.astracode.buildengine.BuildCancellationToken
import com.astracode.buildengine.BuildExecutionEvent
import com.astracode.buildengine.BuildExecutionProfile
import com.astracode.buildengine.BuildProcessRunner
import com.astracode.buildengine.BuildTaskKind
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ManualBuildDisplayTest{
    @Test fun elapsedStopAndFinalSourceEvidenceAreExplicit(){
        val request=ManualBuildDisplay.begin(1000)
        assertEquals(ManualBuildStage.PREPARING,request.stage)
        assertTrue(request.stage.cancellable)
        assertEquals(2500L,request.elapsedAt(3500))
        val running=request.started()
        assertEquals(ManualBuildStage.EXECUTING,running.stage)
        val stop=running.stopping()
        assertEquals(ManualBuildStage.STOPPING,stop.stage)
        assertFalse(stop.stage.cancellable)
        // Late native start/inspection callbacks must not undo the stop request.
        assertEquals(stop,stop.started())
        assertEquals(stop,stop.inspecting())
        assertEquals(stop,stop.stopping())
        val finalizing=stop.finalizing()
        assertTrue(finalizing.stage.active)
        assertFalse(finalizing.stage.cancellable)
        val cancelled=finalizing.finish(ManualBuildStage.CANCELLED,62000,null,null,null)
        assertFalse(cancelled.stage.active)
        assertEquals(61000L,cancelled.elapsedAt(999999))
        assertEquals("01:01",manualBuildElapsedLabel(cancelled.elapsedAt(999999)!!))
        assertNull(cancelled.source)
        assertThrows(IllegalArgumentException::class.java){
            running.finish(ManualBuildStage.SUCCEEDED,2000,7,"left","right")
        }
        val changed=running.inspecting().finalizing().finish(ManualBuildStage.SUCCEEDED,2000,0,"left","right")
        assertEquals(ManualBuildSourceEvidence.CHANGED,changed.source)
        assertEquals(ManualBuildSourceEvidence.MATCHED,running.finish(ManualBuildStage.SUCCEEDED,2000,0,"same","same").source)
        assertEquals(ManualBuildSourceEvidence.UNAVAILABLE,running.finish(ManualBuildStage.SUCCEEDED,2000,0,null,null).source)
        val blocked=ManualBuildDisplay(ManualBuildStage.BLOCKED,recovery=ManualBuildRecovery.TOOLCHAINS)
        assertNull(blocked.elapsedAt(2000))
        assertFalse(blocked.stage.cancellable)
        assertEquals("1:01:01",manualBuildElapsedLabel(3661000))
    }

    @Test fun resultStagesComeFromActualOwnedProcessReceipts(){
        val root=Files.createTempDirectory("astra-build-stage").toFile().canonicalFile
        try{
            fun profile(command:String,timeout:Long=5000)=BuildExecutionProfile("Local fixture",BuildTaskKind.BUILD,
                root,root,listOf("/bin/sh","-c",command),timeoutMillis=timeout)
            val events=mutableListOf<BuildExecutionEvent>()
            val success=BuildProcessRunner().run(profile("printf completed")){event->synchronized(events){events+=event}}
            assertTrue(success.output,success.succeeded)
            assertTrue(events.any{it is BuildExecutionEvent.Started})
            assertEquals(ManualBuildStage.SUCCEEDED,manualBuildResultStage(success))
            val failed=BuildProcessRunner().run(profile("exit 7"))
            assertEquals(7,failed.exitCode)
            assertEquals(ManualBuildStage.FAILED,manualBuildResultStage(failed))
            val token=BuildCancellationToken()
            val cancelled=BuildProcessRunner().run(profile("/bin/sleep 4"),token){event->
                if(event is BuildExecutionEvent.Started)token.cancel()
            }
            assertTrue(cancelled.cancelled)
            assertEquals(ManualBuildStage.CANCELLED,manualBuildResultStage(cancelled))
            val timedOut=BuildProcessRunner().run(profile("/bin/sleep 4",200))
            assertTrue(timedOut.timedOut)
            assertEquals(ManualBuildStage.TIMED_OUT,manualBuildResultStage(timedOut))
        }finally{root.deleteRecursively()}
    }
}
