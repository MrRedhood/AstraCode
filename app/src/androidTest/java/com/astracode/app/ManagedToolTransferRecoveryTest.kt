package com.astracode.app

import android.content.Context
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.terminal.TerminalCommandResult
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ManagedToolTransferRecoveryTest {
    @Test fun interruptedNativeReceiptSurvivesBothNewStartPathsUntilLocalInspectionClearsRecovery() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val store="astra-transfer-test-"+UUID.randomUUID()
        val journal="$store-journal"
        val prefs=context.getSharedPreferences(store,Context.MODE_PRIVATE)
        val native=ToolTransferSpec.apt(listOf("git"))
        val anotherNative=ToolTransferSpec.apt(listOf("openssh"))
        val sdk=ToolTransferSpec.sdk(pocketSdkComponents.first())
        val pending=AtomicBoolean(true)
        val inspections=AtomicInteger(0)
        var second:ManagedToolTransferController?=null
        fun controller()=ManagedToolTransferController(store,journal){ _,packages ->
            assertEquals(native.packages,packages)
            // The controller must permit only this explicit local operation
            // while strict offline is on, not open any external request lease.
            assertTrue(AstraOfflineNetwork.enabled)
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
            inspections.incrementAndGet()
            TerminalCommandResult("dpkg inspection fixture",context.filesDir.path,0,
                "ASTRA_APT_PENDING:"+(if(pending.get())"yes\nASTRA_APT_AUDIT:findings\nASTRA_APT_PACKAGE:git:installed\n"
                else "no\nASTRA_APT_AUDIT:clean\nASTRA_APT_PACKAGE:git:installed\n"),
                "",false,false,1L)
        }
        fun awaitInspection(c:ManagedToolTransferController) {
            val deadline=SystemClock.elapsedRealtime()+10_000
            while(SystemClock.elapsedRealtime()<deadline) {
                var done=false
                instrumentation.runOnMainSync { done=c.state?.phase==ToolTransferPhase.FAILED }
                if(done)return
                SystemClock.sleep(20)
            }
            fail("Local inspection did not settle")
        }
        AstraOfflineNetwork.initialize(context)
        val wasOffline=AstraOfflineNetwork.enabled
        try {
            // Simulate the exact durable record committed before starting dpkg,
            // as if the app process had been killed during installation.
            assertTrue(prefs.edit().putString("target",native.id).putString("phase",ToolTransferPhase.INSTALLING.name)
                .putLong("elapsed",12345).putBoolean("recoveryRequired",false).commit())
            val c=controller()
            instrumentation.runOnMainSync {
                AstraOfflineNetwork.setOffline(context,false)
                c.initialize(context)
                val previous=requireNotNull(c.state)
                assertTrue(previous.recoveryRequired)
                assertEquals(ToolTransferPhase.FAILED,previous.phase)
                assertFalse(c.canStart())
                assertFalse(c.canStartApt())
                assertFalse(c.start(context,sdk))
                assertFalse(c.start(context,anotherNative))
                assertEquals(previous,c.state)
                assertEquals(native.id,prefs.getString("target",""))
                assertEquals(ToolTransferPhase.INSTALLING.name,prefs.getString("phase",""))
                assertEquals(0,AstraOfflineNetwork.activeExternalCount)

                AstraOfflineNetwork.setOffline(context,true)
                assertTrue(c.inspectInstallation(context,previous.operationId))
            }
            awaitInspection(c)
            instrumentation.runOnMainSync {
                val previous=requireNotNull(c.state)
                assertTrue(previous.recoveryRequired)
                assertEquals(native,previous.spec)
                assertEquals(1,inspections.get())
                assertTrue(prefs.getBoolean("recoveryRequired",false))
                AstraOfflineNetwork.setOffline(context,false)
                assertFalse(c.start(context,sdk))
                assertFalse(c.start(context,anotherNative))
                assertEquals(previous,c.state)
                assertEquals(native.id,prefs.getString("target",""))
                assertEquals(ToolTransferPhase.FAILED.name,prefs.getString("phase",""))
                assertEquals(0,AstraOfflineNetwork.activeExternalCount)

                // Reopen from persisted FAILED receipt, then inspect again only
                // after the fixture models a clean local package database.
                val reopened=controller()
                reopened.initialize(context)
                assertFalse(reopened.canStart())
                assertTrue(reopened.state!!.recoveryRequired)
                assertEquals(native,reopened.state!!.spec)
                pending.set(false)
                AstraOfflineNetwork.setOffline(context,true)
                assertTrue(reopened.inspectInstallation(context,reopened.state!!.operationId))
                // This instance settles independently; retain it for the wait.
                second=reopened
            }
            val reopened=requireNotNull(second)
            awaitInspection(reopened)
            instrumentation.runOnMainSync {
                val previous=requireNotNull(reopened.state)
                assertEquals(2,inspections.get())
                assertFalse(previous.recoveryRequired)
                assertEquals(ToolTransferPhase.FAILED,previous.phase)
                assertEquals(native,previous.spec)
                assertTrue(previous.message.contains("earlier installation result is still unverified"))
                assertTrue(reopened.canStart())
                assertTrue(reopened.canStartApt())
                assertFalse(prefs.getBoolean("recoveryRequired",true))
                assertEquals(native.id,prefs.getString("target",""))
                val restored=controller()
                restored.initialize(context)
                assertTrue(restored.canStart())
                assertTrue(restored.canStartApt())
                assertEquals(ToolTransferPhase.FAILED,restored.state!!.phase)
                assertEquals(native,restored.state!!.spec)
                assertEquals(0,AstraOfflineNetwork.activeExternalCount)
            }
        } finally {
            instrumentation.runOnMainSync {
                AstraOfflineNetwork.setOffline(context,wasOffline)
                context.deleteSharedPreferences(store)
                context.deleteSharedPreferences(journal)
            }
        }
    }
}
