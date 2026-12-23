package com.astracode.app

import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class AdvancedFilesExperienceTest{
    private fun file(name:String)=FileEntry(name,name,FileEntryType.FILE,10,Instant.EPOCH,true,true)
    private fun zip(name:String):ByteArray{
        val out=ByteArrayOutputStream()
        ZipOutputStream(out).use{z->z.putNextEntry(ZipEntry(name));z.write("hello".toByteArray());z.closeEntry()}
        return out.toByteArray()
    }
    private fun tar(name:String,type:Char='0'):ByteArray{
        val header=ByteArray(512)
        fun field(value:String,at:Int){System.arraycopy(value.toByteArray(),0,header,at,value.length)}
        field(name,0);field("0000000644",100);field("00000000000",124);header[156]=type.code.toByte()
        field("ustar",257)
        for(i in 148..155)header[i]=32
        field(header.sumOf{it.toInt() and 255}.toString(8).padStart(6,'0')+"\u0000 ",148)
        return header+ByteArray(1024)
    }
    @Test fun fileNestingVisualOnlyAndBatchCollisionGuard(){
        val entries=listOf(file("main.ts"),file("main.test.ts"),file("main.js"),file("other.kt"))
        val groups=localFileNests(entries)
        assertEquals(setOf("main.test.ts","main.js"),groups.single{it.parent.name=="main.ts"}.companions.map{it.name}.toSet())
        assertEquals(setOf("main.ts","other.kt"),groups.map{it.parent.name}.toSet())
        assertEquals(listOf("a/X.kt" to "b/X.kt"),reviewAdvancedBatch(setOf("a/X.kt"),"b","move"))
        assertThrows(IllegalArgumentException::class.java){reviewAdvancedBatch(setOf("a","a/b"),"c","delete")}
        assertThrows(IllegalArgumentException::class.java){reviewAdvancedBatch(setOf("a/X.kt","b/x.kt"),"c","copy")}
    }
    @Test fun readsVirtualZipWithoutExtractionAndRejectsTraversal(){
        val cache=kotlin.io.path.createTempDirectory("virtual-fixture").toFile()
        try{
            val result=inspectVirtualArchive(zip("src/Main.kt"),"sample.apk",cache)
            assertEquals("src",virtualArchiveChildren(result.first,"").single().path)
            assertEquals("hello",inspectVirtualArchive(zip("src/Main.kt"),"sample.jar",cache,"src/Main.kt").second)
            assertTrue(cache.listFiles().orEmpty().isEmpty())
            assertThrows(IllegalArgumentException::class.java){inspectVirtualArchive(zip("../secret.kt"),"bad.zip",cache)}
        }finally{cache.deleteRecursively()}
    }
    @Test fun realTarChecksumInventorySupportsRegularEntriesAndRejectsLinks(){
        val cache=File(System.getProperty("java.io.tmpdir"))
        assertEquals("a.txt",inspectVirtualArchive(tar("a.txt"),"a.tar",cache).first.single().path)
        val buffer=ByteArrayOutputStream()
        GZIPOutputStream(buffer).use{it.write(tar("a.txt"))}
        assertEquals("a.txt",inspectVirtualArchive(buffer.toByteArray(),"a.tar.gz",cache).first.single().path)
        assertThrows(IllegalArgumentException::class.java){inspectVirtualArchive(tar("x",'2'),"link.tar",cache)}
        val bad=tar("a.txt");bad[0]=99
        assertThrows(IllegalArgumentException::class.java){inspectVirtualArchive(bad,"bad.tar",cache)}
    }
}
