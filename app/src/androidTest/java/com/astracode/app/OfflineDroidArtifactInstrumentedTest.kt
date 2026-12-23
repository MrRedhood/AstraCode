package com.astracode.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class OfflineDroidArtifactInstrumentedTest {
    @Test fun readsRealInstalledApkDexAndManifest(){
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val file=File(context.applicationInfo.sourceDir)
        val artifact=droidArtifact(file)
        assertTrue(artifact.entries.any{it.path=="AndroidManifest.xml"})
        assertTrue(artifact.classes.isNotEmpty())
        assertTrue(artifact.classes.any{it.methods.isNotEmpty()})
        assertTrue(droidPackageComponents(context,file).any{it.startsWith("Activity")&&it.contains("MainActivity")})
    }
}
