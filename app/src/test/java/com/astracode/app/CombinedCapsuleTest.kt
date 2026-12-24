package com.astracode.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CombinedCapsuleTest {
    @Test fun sourceAndMultipleAuthenticatedPacketsAreBoundAndStreamed(){
        val root=Files.createTempDirectory("combined-capsule").toFile().canonicalFile
        val pass="combined-capsule-fixture".toCharArray()
        try{
            val metadata=mapOf("entry" to "{}","key" to "a".repeat(64),"history" to "{}","run" to "{}","workbench" to "{}",
                "rules" to "{}","ui" to "{}","checkpoint" to "{}","mission" to "{}",
                "capsule-assets" to encodeCapsuleExtras(mapOf("report.txt" to "Local result".toByteArray())),
                "capsule-config" to """{"offline-workflows":{},"source-architecture":"host","source-sdk":"36"}""")
            val source=sealPortableCapsule(PortableCapsule(metadata,byteArrayOf(1,2,3)),pass)
            val manifests=mutableListOf<RuntimePacketManifest>()
            val packets=(0..1).map{index->
                val dir=File(root,"src-"+index).apply{mkdir()}
                val piece=File(dir,"pack_1_arm64.deb").apply{writeBytes(ByteArray(180_001){((it+index)%251).toByte()})}
                val digest=runtimePacketDigest(piece)
                val manifestFile=File(dir,"manifest.sha256").apply{writeText(digest.sha+"  ./"+piece.name+"\n")}
                val receipt=OfflineRuntimePack("a".repeat(32),"b".repeat(64),runtimePacketDigest(manifestFile).sha,mapOf("pack" to "1"))
                val files=listOf(manifestFile,piece)
                val manifest=RuntimePacketManifest(RuntimePacketKind.APT,"aarch64",receipt.encode(),files.map{runtimePacketDigest(it)})
                manifests+=manifest
                File(root,"packet-"+index).apply{outputStream().use{writeRuntimePacket(it,manifest,files,pass)}}
            }
            val output=ByteArrayOutputStream().also{writeCombinedCapsule(it,source,packets,pass)}.toByteArray()
            fun stage()=Files.createTempDirectory(root.toPath(),"stage-").toFile().canonicalFile
            val restored=readCombinedCapsule(output.inputStream(),stage(),pass)
            assertEquals(metadata,openPortableCapsule(restored.source,pass).metadata)
            assertEquals(manifests,restored.packets.map{it.inputStream().use{readRuntimePacket(it,pass)}})
            val tampered=output.copyOf().also{it[it.lastIndex]=(it[it.lastIndex].toInt() xor 1).toByte()}
            assertTrue(runCatching{readCombinedCapsule(tampered.inputStream(),stage(),pass)}.isFailure)
            assertTrue(runCatching{readCombinedCapsule(output.copyOf(output.size-1).inputStream(),stage(),pass)}.isFailure)
            assertTrue(runCatching{readCombinedCapsule((output+1.toByte()).inputStream(),stage(),pass)}.isFailure)
            assertTrue(runCatching{readCombinedCapsule(output.inputStream(),stage(),"different-fixture-pass".toCharArray())}.isFailure)
            // Swapping valid same-length independently authenticated packets
            // does not pass the binding MAC for this project envelope.
            val offset=8+16+4+4+2*8+source.size
            val n=packets[0].length().toInt()
            assertEquals(n.toLong(),packets[1].length())
            val swapped=output.copyOf()
            output.copyInto(swapped,offset,offset+n,offset+2*n)
            output.copyInto(swapped,offset+n,offset,offset+n)
            assertTrue(runCatching{readCombinedCapsule(swapped.inputStream(),stage(),pass)}.isFailure)
        }finally{root.deleteRecursively();pass.fill('\u0000')}
    }
}
