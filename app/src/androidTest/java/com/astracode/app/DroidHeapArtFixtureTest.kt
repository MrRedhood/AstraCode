package com.astracode.app

import android.content.Context
import android.os.Debug
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DroidHeapArtFixtureTest{
    private class RetentionMarker(val number:Int)
    private val retained=ArrayList<RetentionMarker>()
    @Test fun actualArtHeapContainsKnownRetainedClass(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val dump=File.createTempFile("test-heap-",".hprof",context.cacheDir)
        try{
            // Emulator test process only; no user's app/account data. Retain synthetic objects and
            // parse the actual ART dump before deleting it. No raw heap content or upload.
            repeat(12){retained+=RetentionMarker(it)}
            Debug.dumpHprofData(dump.absolutePath)
            assertTrue(dump.length() in 1..128L*1024*1024)
            val observed=dump.inputStream().use{droidHeapHistogram(it)}
            assertTrue(observed.objectRecords>0)
            val count=observed.classes.filterKeys{it.endsWith("DroidHeapArtFixtureTest\$RetentionMarker")}.values.sumOf{it.instances}
            assertTrue("Synthetic retained class was not found", count>=12)
            assertEquals(66,retained.sumOf{it.number})
        }finally{retained.clear();dump.delete()}
    }
}
