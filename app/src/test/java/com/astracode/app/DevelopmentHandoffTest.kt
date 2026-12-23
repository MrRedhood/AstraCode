package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DevelopmentHandoffTest{
    private val files=mapOf("src/Main.kt" to "class Main")
    private val transfer=DevelopmentHandoff(sourceFingerprint(files),files.size,"Finish app","sh gradlew assembleDebug","sh gradlew test","Keep local data","Build","Paused")
    @Test fun sourceBindingAndRoundTrip(){
        val decoded=DevelopmentHandoff.decode(transfer.encode())
        assertEquals(transfer,decoded)
        assertTrue(decoded.matches(files))
        assertFalse(decoded.matches(files+("src/Main.kt" to "changed")))
        assertFalse(decoded.matches(files+("src/Other.kt" to "extra")))
    }
    @Test fun authenticatedLiveLoopbackAndTamperRejection(){
        val server=ProjectTransferServer("127.0.0.1",true)
        val invite=parseHandoffInvite(handoffInvite(server.invite),true)
        val payload=sealDevelopmentHandoff(server.invite,transfer)
        val corrupt=payload.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
        assertTrue(runCatching{openDevelopmentHandoff(invite,corrupt)}.isFailure)
        val executor=Executors.newSingleThreadExecutor()
        val future=executor.submit{server.serve(payload,10)}
        try{
            val bytes=ProjectTransferReceiver(invite,true).use{it.receive()}
            assertEquals(transfer,openDevelopmentHandoff(invite,bytes))
            future.get(10,TimeUnit.SECONDS)
        }finally{server.close();invite.destroy();server.invite.destroy();executor.shutdownNow()}
    }
}
