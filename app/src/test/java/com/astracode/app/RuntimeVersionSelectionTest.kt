package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class RuntimeVersionSelectionTest {
    @Test fun commonRangesAndUnknownVersionsAreNeverSilentlyAccepted() {
        assertEquals(true,runtimeVersionMatches(RuntimeVersion(20,2,5),"^18 || >=20 <23"))
        assertEquals(false,runtimeVersionMatches(RuntimeVersion(24),"^18 || >=20 <23"))
        assertEquals(true,runtimeVersionMatches(RuntimeVersion(3,11,5),">=3.10,<3.14"))
        assertEquals(null,runtimeVersionMatches(RuntimeVersion(20),"latest"))
        assertEquals(false,runtimeVersionMatches(RuntimeVersion(1),"^0.2.3"))
    }
    @Test fun actualNodeAndNpmVersionsMustMatchManifestBeforeSelecting() {
        val files=mapOf("package.json" to """{"engines":{"node":">=20 <23","npm":"^10"}}""")
        val requirements=runtimeRequirements(detectRuntimeCandidates(files).single(),files)
        val old=observedRuntimeVersions("ASTRA_RUNTIME:node\nASTRA_RUNTIME:npm\nASTRA_VERSION:node:v18.0.0\nASTRA_VERSION:npm:10.2.0")
        assertFalse(assessRuntime(requirements,old).compatible)
        val newer=observedRuntimeVersions("ASTRA_RUNTIME:node\nASTRA_RUNTIME:npm\nASTRA_VERSION:node:v20.3.0\nASTRA_VERSION:npm:10.2.0")
        assertTrue(assessRuntime(requirements,newer).compatible)
        assertFalse(assessRuntime(requirements,newer.copy(versions=newer.versions-"npm")).compatible)
    }
    @Test fun sdkAndGradleCompatibilityBoundAndroidJavaSelection() {
        val files=mapOf("settings.gradle.kts" to "","app/src/main/AndroidManifest.xml" to "",
            "app/build.gradle.kts" to "android {\n compileSdk = 35\n}",
            "gradle/wrapper/gradle-wrapper.properties" to "distributionUrl=https://services.gradle.org/distributions/gradle-8.3-bin.zip")
        val req=runtimeRequirements(detectRuntimeCandidates(files).single(),files)
        assertTrue("sdk35" in req.candidate.required);assertFalse("sdk36" in req.candidate.required)
        assertTrue(runtimeVersionProbe(req).contains("android-35/android.jar"))
        val observed=RuntimeObservations(req.candidate.required,mapOf("java" to RuntimeVersion(21),"javac" to RuntimeVersion(21)))
        assertFalse(assessRuntime(req,observed).compatible)
        val compatible=observed.copy(versions=mapOf("java" to RuntimeVersion(17,0,5),"javac" to RuntimeVersion(17,0,5)))
        assertTrue(assessRuntime(req,compatible).compatible)
    }
}
