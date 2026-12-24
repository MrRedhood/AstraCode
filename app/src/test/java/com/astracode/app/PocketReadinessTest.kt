package com.astracode.app

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PocketReadinessTest{
    @Test fun dependencyProbeChecksActualLocalPrerequisites(){
        val stage=Files.createTempDirectory("pocket-readiness").toFile().canonicalFile
        try{
            val allocation=PocketBuildAllocation(1,512,null,"test")
            val gradle=pocketDependencyProbeScript(PocketTarget.ANDROID,"8.14.3",36,emptyMap(),stage,allocation)
            assertTrue(gradle.contains("--offline --no-daemon"))
            assertTrue(gradle.contains("--no-configuration-cache --no-build-cache"))
            assertTrue(gradle.contains("--init-script "+shellQuote(stage.resolve("pocket-dependency-readiness.gradle").absolutePath)))
            assertTrue(gradle.contains(":app:astraOfflineArtifactReadiness"))
            assertFalse(gradle.contains(":app:dependencies"))
            assertTrue(gradle.contains("ASTRA_DEPENDENCY_ARTIFACTS_OK"))
            assertFalse(gradle.contains("sh gradlew"))
            val node=pocketDependencyProbeScript(PocketTarget.NODE,"",0,emptyMap(),stage,allocation)
            assertTrue(node.contains("npm ci --offline --ignore-scripts"))
            assertTrue(node.contains("--git=/dev/null"))
            assertTrue(node.contains(shellQuote(stage.absolutePath)))
            val python=pocketDependencyProbeScript(PocketTarget.PYTHON,"",0,emptyMap(),stage,allocation)
            assertTrue(python.contains("importlib.metadata"))
            assertTrue(python.contains("python -m pip check"))
            val cmake=pocketDependencyProbeScript(PocketTarget.CMAKE,"",0,emptyMap(),stage,allocation)
            assertTrue(cmake.contains("FETCHCONTENT_FULLY_DISCONNECTED=ON"))
        }finally{stage.deleteRecursively()}
    }
    @Test fun androidArtifactEvidenceRequiresAllExactNonduplicateBoundedCounts(){
        val markers=listOf(
            "ASTRA_DEPENDENCY_ARTIFACTS_OK:debugCompileClasspath:23",
            "ASTRA_DEPENDENCY_ARTIFACTS_OK:debugRuntimeClasspath:25",
            "ASTRA_DEPENDENCY_ARTIFACTS_OK:debugUnitTestRuntimeClasspath:0"
        )
        val valid=markers.joinToString("\n")
        assertEquals(mapOf("debugCompileClasspath" to 23,"debugRuntimeClasspath" to 25,"debugUnitTestRuntimeClasspath" to 0),pocketAndroidArtifactCounts(valid))
        assertNull(pocketAndroidArtifactCounts(markers.take(2).joinToString("\n")))
        assertNull(pocketAndroidArtifactCounts(valid+"\n"+markers[0]))
        assertNull(pocketAndroidArtifactCounts(valid.replace(":23",":4097")))
        assertNull(pocketAndroidArtifactCounts(valid.replace(":23",":-1")))
        assertNull(pocketAndroidArtifactCounts(valid+"\nASTRA_DEPENDENCY_ARTIFACTS_OK:releaseRuntimeClasspath:1"))
        assertNull(pocketAndroidArtifactCounts(valid.replace("ARTIFACTS_OK","CONFIGURATION_OK")))
    }
    @Test fun historicalGraphAndIncompleteReportsDoNotLookLikeNewPayloadEvidence(){
        val old=mapOf("source" to "same","target" to "ANDROID","summary" to "Old graph report")
        assertTrue(pocketReadinessStatusText(old,"same").contains("Legacy graph-only report"))
        val completed=old+mapOf("schema" to "2","status" to "completed")
        assertFalse(pocketReadinessStatusText(completed,"same").contains("Legacy graph-only"))
        assertTrue(pocketReadinessStatusText(completed,"different").contains("Source changed"))
        for(status in listOf("checking","incomplete","unknown")){
            val report=pocketReadinessStatusText(completed+("status" to status),"same")
            assertTrue(report.contains("no verified completion"))
            assertFalse(report.contains("fingerprint matches"))
        }
    }
}
