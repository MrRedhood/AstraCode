package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class PrivateSyncSafetyTest{
    @Test fun positiveAbsenceNeverInferredFromExistingOrRedirectedPath(){
        val root=Files.createTempDirectory("astra-positive-absence")
        try{
            FileManagementSystem(root).use{storage->
                storage.writeText("present.kt","val x=1")
                assertFalse(confirmedPrivateSyncAbsence(storage,"present.kt"))
                assertTrue(confirmedPrivateSyncAbsence(storage,"missing.kt"))
                assertTrue(confirmedPrivateSyncAbsence(storage,"missing-dir/child.kt"))
                Files.createSymbolicLink(root.resolve("redirect"),root.resolve("missing-dir"))
                assertFalse(confirmedPrivateSyncAbsence(storage,"redirect/child.kt"))
            }
        }finally{root.toFile().deleteRecursively()}
    }
    private fun meta()=mapOf("settings:architecture" to "Layers","settings:coding" to "Formatting","settings:testing" to "Tests","settings:quality" to "",
        "progress:goal" to "Build demo","progress:build" to "build","progress:tests" to "test","progress:notes" to "Draft","progress:phase" to "Draft")
    @Test fun malformedNonStringPeerFieldsNeverCoerced(){
        val current=meta()+mapOf("source:Main.kt" to "val x=1")
        val packet=CrossDeviceSyncPacket("demo",syncHashes(current),current)
        val encoded=org.json.JSONObject(packet.encode().toString(Charsets.UTF_8))
        encoded.getJSONObject("current").put("progress:goal",123)
        assertTrue(runCatching{CrossDeviceSyncPacket.decode(encoded.toString().toByteArray())}.isFailure)
        val valid=org.json.JSONObject(packet.encode().toString(Charsets.UTF_8))
        valid.getJSONObject("current").put("source:Main.kt",org.json.JSONObject().put("code","bad"))
        assertTrue(runCatching{CrossDeviceSyncPacket.decode(valid.toString().toByteArray())}.isFailure)
    }
    @Test fun wallDeadlineClosesStalledRealLoopbackSocket(){
        val executor=Executors.newSingleThreadExecutor()
        ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1")).use{server->
            val client=Socket("127.0.0.1",server.localPort)
            val accepted=server.accept()
            try{
                val future=executor.submit<Boolean>{runCatching{accepted.getInputStream().read()}.isFailure}
                privateTransferDeadline(accepted,1).use{
                    assertTrue(future.get(4,TimeUnit.SECONDS))
                }
            }finally{client.close();accepted.close();executor.shutdownNow()}
        }
    }
}
