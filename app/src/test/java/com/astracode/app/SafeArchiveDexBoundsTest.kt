package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import java.util.zip.CRC32

class SafeArchiveDexBoundsTest{
    @Test fun centralIndexValidatesActualCountsBeforeZipFile(){
        val f=File.createTempFile("bounded-zip-",".zip")
        try{
            ZipOutputStream(f.outputStream()).use{z->z.putNextEntry(ZipEntry("a.txt"));z.write("a".toByteArray());z.closeEntry()}
            preflightLocalZip(f,10,1024)
            val raw=f.readBytes()
            val end=raw.size-22
            raw[end+8]=2;raw[end+10]=2 // claim two central records but only one exists
            f.writeBytes(raw)
            assertTrue(runCatching{preflightLocalZip(f,10,1024)}.isFailure)
        }finally{f.delete()}
    }
    @Test fun actualZipCrcRejectsDifferentBytes(){
        val bytes="safe".toByteArray()
        val entry=ZipEntry("data").apply{size=bytes.size.toLong();crc=CRC32().apply{update(bytes)}.value}
        verifyLocalZipCrc(entry,bytes)
        assertThrows(IllegalArgumentException::class.java){verifyLocalZipCrc(entry,"oops".toByteArray())}
    }
    private fun dexStringBounds():ByteArray{
        val b=ByteArray(119)
        "dex\n035\u0000".toByteArray(Charsets.US_ASCII).copyInto(b)
        fun put(at:Int,n:Int){repeat(4){b[at+it]=(n ushr (8*it)).toByte()}}
        put(32,b.size);put(36,112);put(40,0x12345678)
        put(56,1);put(60,112);put(104,3);put(108,116);put(112,116)
        b[116]=1;b[117]=65;b[118]=0
        return b
    }
    @Test fun dexBoundsRejectMalformedAdvertisedStringsAndSections(){
        val valid=dexStringBounds()
        checkLocalDexBounds(valid)
        assertTrue(runCatching{checkLocalDexBounds(valid.copyOf().apply{this[116]=0;this[117]=65})}.isFailure)
        assertTrue(runCatching{checkLocalDexBounds(valid.copyOf().apply{this[118]=66})}.isFailure)
        assertTrue(runCatching{checkLocalDexBounds(valid.copyOf().apply{this[56]=-1;this[57]=-1;this[58]=-1;this[59]=-1})}.isFailure)
        assertTrue(runCatching{checkLocalDexBounds(valid.copyOf().apply{this[112]=0})}.isFailure)
    }
}
