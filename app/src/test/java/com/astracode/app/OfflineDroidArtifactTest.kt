package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

class OfflineDroidArtifactTest {
    private fun apk(entries:Map<String,ByteArray>):File {
        val file=File.createTempFile("inspect-", ".apk")
        ZipOutputStream(file.outputStream()).use{z->
            (mapOf("AndroidManifest.xml" to byteArrayOf(1))+entries).forEach{(name,bytes)->
                z.putNextEntry(ZipEntry(name));z.write(bytes);z.closeEntry()
            }
        }
        return file
    }
    private fun arm64():ByteArray=ByteArray(64).apply{
        this[0]=0x7f;this[1]=0x45;this[2]=0x4c;this[3]=0x46
        this[4]=2;this[5]=1;this[6]=1;this[16]=3;this[18]=183.toByte();this[52]=64
    }
    @Test fun comparesActualResourceBytesAndElfAbi() {
        val a=apk(mapOf("res/a.png" to byteArrayOf(1,2),"assets/b" to byteArrayOf(1),"lib/arm64-v8a/libx.so" to arm64()))
        val b=apk(mapOf("res/a.png" to byteArrayOf(2,1),"assets/c" to byteArrayOf(1),"lib/x86/libx.so" to arm64()))
        try{
            val old=droidArtifact(a);val new=droidArtifact(b)
            assertEquals(mapOf("res/a.png" to "Changed","assets/b" to "Removed","assets/c" to "Added"),
                droidCompareResources(old,new).associate{it.path to it.kind})
            assertTrue(old.native.single().matchesAbi!!)
            assertFalse(new.native.single().matchesAbi!!)
            assertTrue(droidSizeReport(new).any{it.startsWith("Native libraries")})
        }finally{a.delete();b.delete()}
    }
    @Test fun rejectsTraversalAndIdentifiesTruncation(){
        val file=apk(mapOf("../res/a" to byteArrayOf(1)))
        try{assertThrows(IllegalArgumentException::class.java){droidArtifact(file)}}finally{file.delete()}
        assertFalse(droidElf(arm64().copyOf(20))!!.valid)
        assertNull(droidElf(byteArrayOf(0,1,2)))
    }
    @Test fun identifiesOnlyIdenticalHashedResourceCandidates(){
        val data=ByteArray(1200){(it%19).toByte()}
        val f=apk(mapOf("res/a" to data,"res/b" to data,"assets/z" to data.copyOf().apply{this[0]=42}))
        try{val text=droidSizeReport(droidArtifact(f)).joinToString("\n")
            assertTrue(text.contains("Identical content candidate"))
            assertTrue(text.contains("res/a, res/b"))
            assertFalse(text.substringAfter("Identical content candidate").contains("assets/z"))
        }finally{f.delete()}
    }
}
