package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class PtyScreenActualSessionTest{
    @Test fun realLocalPtyScreenCaptureAndEncryptedWorkspaceHistory(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"pty-record").toFile()
        val terminal=EmbeddedTerminal(context,root)
        val records=ProjectRecords(context,UUID.randomUUID().toString())
        val other=ProjectRecords(context,UUID.randomUUID().toString())
        try{
            instrumentation.runOnMainSync{
                terminal.start(root.absolutePath)
                assertNotNull(terminal.failure,terminal.session)
                // The exact marker is not present in the echoed command.
                terminal.session!!.write("printf '%s%s\\n' ASTRA_REC_ actual_output\n")
            }
            var seen:PtyScreenCapture?=null
            val deadline=android.os.SystemClock.elapsedRealtime()+30000
            while(seen==null&&android.os.SystemClock.elapsedRealtime()<deadline){
                instrumentation.runOnMainSync{
                    val sample=terminal.captureReviewedScreen("Tests")
                    if(sample.lines.any{it.trim()=="ASTRA_REC_actual_output"})seen=sample
                }
                if(seen==null)Thread.sleep(100)
            }
            val capture=requireNotNull(seen){"Real PTY output did not reach the screen"}
            assertEquals(terminal.captureRunId,capture.runId)
            val index=capture.lines.indexOfFirst{it.trim()=="ASTRA_REC_actual_output"}
            assertTrue(index>=0)
            val saved=saveReviewedPtyCapture(capture,setOf(index))
            assertEquals("ASTRA_REC_actual_output",saved.output.trim())
            storePtyCaptures(records,listOf(saved))
            assertEquals(listOf(saved),loadPtyCaptures(records))
            assertTrue(loadPtyCaptures(other).isEmpty())
            instrumentation.runOnMainSync{terminal.close();assertNull(terminal.captureRunId);assertTrue(runCatching{terminal.captureReviewedScreen("Tests")}.isFailure)}
        }finally{
            instrumentation.runOnMainSync{terminal.closeWorkspace()}
            storePtyCaptures(records,emptyList())
            assertTrue(loadPtyCaptures(records).isEmpty())
            root.deleteRecursively()
        }
    }
}
