package com.astracode.app

import com.astracode.filesystem.WorkspaceTextConflictException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardOpenOption

class StandaloneDocumentRecoveryTest {
    @get:Rule val temporary=TemporaryFolder()
    private fun fixture(bytes:ByteArray):Pair<java.io.File,StandaloneDocumentRecovery>{
        val source=temporary.newFile("provider.txt").also{it.writeBytes(bytes)}
        return source to StandaloneDocumentRecovery(temporary.root.resolve("private-originals"))
    }
    @Test fun rejectsSameSizeSameTimestampAndRawRepairDriftWithoutOpeningOutput(){
        val (source,recovery)=fixture(byteArrayOf(0xEF.toByte(),0xBB.toByte(),0xBF.toByte(),0xFF.toByte()))
        val key=recovery.key("content://fixture/one")
        val expected=recovery.checksum(source.readBytes())
        val time=Files.getLastModifiedTime(source.toPath())
        val newer=byteArrayOf(0xEF.toByte(),0xBB.toByte(),0xBF.toByte(),0xFE.toByte())
        source.writeBytes(newer);Files.setLastModifiedTime(source.toPath(),time)
        var writes=0
        assertThrows(WorkspaceTextConflictException::class.java){
            recovery.save(key,"Test.kt",expected,"draft".toByteArray(),{source.inputStream()},{writes++;source.outputStream()})
        }
        assertEquals(0,writes);assertArrayEquals(newer,source.readBytes());assertFalse(recovery.pending(key))
    }
    @Test fun externalEditBetweenBackupAndPublicationNeverOpensOutput(){
        val (source,recovery)=fixture("old".toByteArray())
        val key=recovery.key("content://fixture/one");val expected=recovery.checksum(source.readBytes())
        var reads=0;var writes=0
        assertThrows(WorkspaceTextConflictException::class.java){
            recovery.save(key,"Test.kt",expected,"draft".toByteArray(),{
                if(++reads==2)source.writeText("new")
                source.inputStream()
            },{writes++;source.outputStream()})
        }
        assertEquals(0,writes);assertEquals("new",source.readText());assertTrue(recovery.pending(key))
        val exported=temporary.newFile("unchanged-original.bin")
        recovery.export(key,{exported.inputStream()},{exported.outputStream()})
        assertEquals("old",exported.readText());assertFalse(recovery.pending(key))
    }
    @Test fun savesCanonicalBytesAndPublishesSuccessiveExactDigestReceipts(){
        val (source,recovery)=fixture(byteArrayOf(0xEF.toByte(),0xBB.toByte(),0xBF.toByte(),65))
        val key=recovery.key("content://fixture/one");val expected=recovery.checksum(source.readBytes())
        val first="A\uFFFD".toByteArray();val second="next".toByteArray()
        val sha=recovery.save(key,"Test.kt",expected,first,{source.inputStream()},{source.outputStream()})
        assertEquals(recovery.checksum(first),sha);assertArrayEquals(first,source.readBytes());assertFalse(recovery.pending(key))
        val sha2=recovery.save(key,"Test.kt",sha,second,{source.inputStream()},{source.outputStream()})
        assertEquals(recovery.checksum(second),sha2);assertArrayEquals(second,source.readBytes());assertFalse(recovery.pending(key))
    }
    @Test fun partialProviderWriteRetainsExactOriginalAcrossReopenAndNeverRollsBackUnknownBytes(){
        val original=byteArrayOf(0xEF.toByte(),0xBB.toByte(),0xBF.toByte(),0xFF.toByte(),65)
        val (source,recovery)=fixture(original)
        val key=recovery.key("content://fixture/one");val expected=recovery.checksum(original)
        var writes=0
        assertThrows(IOException::class.java){
            recovery.save(key,"Test.kt",expected,"draft".toByteArray(),{source.inputStream()},{
                writes++
                object:OutputStream(){
                    override fun write(b:Int){error("Unexpected single-byte write")}
                    override fun write(b:ByteArray,off:Int,len:Int){
                        source.writeBytes(b.copyOfRange(off,off+2))
                        // Another actor changes the provider before the write
                        // failure is returned. It must never be overwritten.
                        source.writeText("outside")
                        throw IOException("Provider failed after truncation")
                    }
                }
            })
        }
        assertEquals(1,writes);assertEquals("outside",source.readText());assertTrue(recovery.pending(key))
        val reopened=StandaloneDocumentRecovery(temporary.root.resolve("private-originals"))
        assertTrue(reopened.pending(key))
        assertThrows(WorkspaceTextConflictException::class.java){
            reopened.save(key,"Test.kt",reopened.checksum(source.readBytes()),"retry".toByteArray(),{source.inputStream()},{writes++;source.outputStream()})
        }
        assertEquals(1,writes);assertEquals("outside",source.readText())
        val destination=temporary.newFile("export.bin")
        // Failed verification does not discard the only private original.
        assertThrows(IllegalStateException::class.java){
            reopened.export(key,{java.io.ByteArrayInputStream(byteArrayOf(0))},{destination.outputStream()})
        }
        assertTrue(reopened.pending(key))
        reopened.export(key,{destination.inputStream()},{destination.outputStream()})
        assertArrayEquals(original,destination.readBytes());assertFalse(reopened.pending(key));assertEquals("outside",source.readText())
    }
    @Test fun outputOpenFailureRetainsOriginalUntilVerifiedExport(){
        val (source,recovery)=fixture("original".toByteArray())
        val key=recovery.key("content://fixture/one");val expected=recovery.checksum(source.readBytes())
        assertThrows(IOException::class.java){
            recovery.save(key,"Test.kt",expected,"draft".toByteArray(),{source.inputStream()},{throw IOException("Output refused")})
        }
        assertEquals("original",source.readText());assertTrue(recovery.pending(key))
        val exported=temporary.newFile("refused-original.bin")
        recovery.export(key,{exported.inputStream()},{exported.outputStream()})
        assertEquals("original",exported.readText());assertFalse(recovery.pending(key))
    }
    @Test fun digestBoundRecoveryRefusesCorruptedBackupBeforeExport(){
        val (source,recovery)=fixture("original".toByteArray());val key=recovery.key("content://fixture/one")
        assertThrows(IOException::class.java){
            recovery.save(key,"Test.kt",recovery.checksum(source.readBytes()),"draft".toByteArray(),{source.inputStream()},{
                source.writeText("partial")
                throw IOException("Provider failed after truncate")
            })
        }
        val backup=temporary.root.resolve("private-originals").listFiles()!!.single()
        backup.writeText("tampered")
        var destinationOpened=false
        assertThrows(IllegalStateException::class.java){
            recovery.export(key,{error("No read")},{destinationOpened=true;error("No write")})
        }
        assertFalse(destinationOpened);assertTrue(recovery.pending(key));assertEquals("partial",source.readText())
    }
}
