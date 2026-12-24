package com.astracode.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the actual ContentResolver/FileProvider path without composing
 * MainActivity, so the curated Android API 26 suite runs this regression too. */
@RunWith(AndroidJUnit4::class)
class StandaloneDocumentRecoveryUiTest {
    @Test
    fun standaloneAuthorizedProviderSaveChecksRawBytesAndStrictOfflineGate(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val network=com.astracode.connectors.AstraOfflineNetwork
        val previousOffline=network.enabled
        val root=File(context.cacheDir,"preview-apks").also{it.mkdirs()}
        val file=File.createTempFile("standalone-save-", ".txt", root)
        try{
            val uri=androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".previewfiles",file)
            network.setOffline(context,false)
            val original=byteArrayOf(0xEF.toByte(),0xBB.toByte(),0xBF.toByte(),0xFF.toByte(),65)
            file.writeBytes(original)
            val loaded=readStandaloneDocument(context,uri)
            assertTrue(loaded.wasRepaired)
            val newer=byteArrayOf(0xEF.toByte(),0xBB.toByte(),0xBF.toByte(),0xFE.toByte(),65)
            val stamp=Files.getLastModifiedTime(file.toPath())
            file.writeBytes(newer);Files.setLastModifiedTime(file.toPath(),stamp)
            // Both raw files decode to the same repaired text and have the
            // same size/time. The real ContentResolver must still refuse.
            assertEquals(loaded.text,readStandaloneDocument(context,uri).text)
            val stale=runCatching{writeStandaloneDocument(context,uri,"fixture.txt","draft",loaded.sourceSha256)}.exceptionOrNull()
            assertTrue(stale is com.astracode.filesystem.WorkspaceTextConflictException)
            assertArrayEquals(newer,file.readBytes())

            file.writeBytes(original)
            val saved=writeStandaloneDocument(context,uri,"fixture.txt",loaded.text,loaded.sourceSha256)
            assertArrayEquals(saved.text.toByteArray(Charsets.UTF_8),file.readBytes())
            assertEquals(saved.sha256,readStandaloneDocument(context,uri).sourceSha256)

            network.setOffline(context,true)
            // This app's preview provider isn't a declared Android local
            // document authority. The production unknown-provider gate must
            // reject before either reading or opening the destructive output.
            assertTrue(runCatching{readStandaloneDocument(context,uri)}.exceptionOrNull() is com.astracode.connectors.AstraOfflineException)
            assertTrue(runCatching{writeStandaloneDocument(context,uri,"fixture.txt","blocked",saved.sha256)}.exceptionOrNull() is com.astracode.connectors.AstraOfflineException)
            assertArrayEquals(saved.text.toByteArray(Charsets.UTF_8),file.readBytes())
        }finally{
            try{network.setOffline(context,previousOffline)}finally{file.delete()}
        }
    }
}
