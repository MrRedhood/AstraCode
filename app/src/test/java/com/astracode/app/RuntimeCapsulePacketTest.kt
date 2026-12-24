package com.astracode.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class RuntimeCapsulePacketTest {
    @Test fun actualStreamedCacheContentsAuthenticateEveryChunkAndRejectTampering(){
        val source=Files.createTempDirectory("runtime-packet-src").toFile()
        val target=Files.createTempDirectory("runtime-packet-dst").toFile()
        val pass="fixture-long-runtime-pass".toCharArray()
        try{
            // Data packet codec fixture; not a real Debian archive or install.
            val data=ByteArray(180_001){(it%251).toByte()}
            val piece=File(source,"runtime_1_arm64.deb").apply{writeBytes(data)}
            val digest=runtimePacketDigest(piece)
            val index=File(source,"manifest.sha256").apply{writeText(digest.sha+"  ./"+piece.name+"\n")}
            val receipt=OfflineRuntimePack("a".repeat(32),"b".repeat(64),runtimePacketDigest(index).sha,mapOf("runtime" to "1"))
            val files=listOf(index,piece)
            val manifest=RuntimePacketManifest(RuntimePacketKind.APT,"aarch64",receipt.encode(),files.map{runtimePacketDigest(it)})
            verifyRuntimePacketFiles(manifest,files)
            val encoded=ByteArrayOutputStream().also{writeRuntimePacket(it,manifest,files,pass)}.toByteArray()
            assertEquals(manifest,readRuntimePacket(encoded.inputStream(),pass,target))
            assertArrayEquals(data,File(target,piece.name).readBytes())
            assertEquals(manifest,readRuntimePacket(encoded.inputStream(),pass,null))
            assertTrue(runCatching{readRuntimePacket(encoded.copyOf(encoded.size-1).inputStream(),pass,null)}.isFailure)
            val tampered=encoded.copyOf().also{it[it.size/2]=(it[it.size/2].toInt() xor 1).toByte()}
            assertTrue(runCatching{readRuntimePacket(tampered.inputStream(),pass,null)}.isFailure)
            assertTrue(runCatching{readRuntimePacket((encoded+byteArrayOf(1)).inputStream(),pass,null)}.isFailure)
            piece.appendBytes(byteArrayOf(3))
            assertTrue(runCatching{writeRuntimePacket(ByteArrayOutputStream(),manifest,files,pass)}.isFailure)
        }finally{pass.fill('\u0000');source.deleteRecursively();target.deleteRecursively()}
    }
    @Test fun manifestPathAndDigestAreStrict(){
        assertTrue(runCatching{RuntimePacketEntry("../file",1,"a".repeat(64))}.isFailure)
        assertTrue(runCatching{packetManifestInventory("a".repeat(64)+"  ./../file.deb")}.isFailure)
        assertTrue(runCatching{packetManifestInventory("a".repeat(64)+"  ./foo.deb\n"+"b".repeat(64)+"  foo.deb")}.isFailure)
        assertTrue(runCatching{runtimeGradleIdentity("""{"version":"../../bad","sha":"bad"}""")}.isFailure)
    }
}
