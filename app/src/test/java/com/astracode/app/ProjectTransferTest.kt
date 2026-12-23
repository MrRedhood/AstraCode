package com.astracode.app

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ProjectTransferTest {
    @Test fun loopbackHandshakeRejectsWrongOneTimeKeyThenTransfersOnlyToAuthenticatedPeer() {
        val server=ProjectTransferServer("127.0.0.1",true)
        val executor=Executors.newSingleThreadExecutor()
        val payload=ByteArray(180000){(it%251).toByte()}
        val good=ProjectTransferInvite.parse(server.invite.encode(),true)
        val bad=ProjectTransferInvite.parse("astra-p2p-1:127.0.0.1:"+server.invite.port+":"+"0".repeat(64),true)
        try {
            val future=executor.submit { server.serve(payload,10) }
            assertTrue(runCatching{ProjectTransferReceiver(bad,true).receive()}.isFailure)
            assertArrayEquals(payload,ProjectTransferReceiver(good,true).receive())
            future.get(5,TimeUnit.SECONDS)
            assertTrue(runCatching{ProjectTransferReceiver(good,true).receive()}.isFailure)
        } finally {server.close();server.invite.destroy();good.destroy();bad.destroy();executor.shutdownNow()}
    }
    @Test fun noPublicAddressOrHostnameIsAcceptedForUserTransfer() {
        assertTrue(runCatching{privateTransferAddress("8.8.8.8")}.isFailure)
        assertTrue(runCatching{privateTransferAddress("127.0.0.1")}.isFailure)
        assertTrue(runCatching{privateTransferAddress("example.org")}.isFailure)
        assertEquals("192.168.1.5",privateTransferAddress("192.168.1.5").hostAddress)
    }
}
