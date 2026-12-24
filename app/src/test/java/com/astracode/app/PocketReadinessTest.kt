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
            assertTrue(gradle.contains("debugCompileClasspath debugRuntimeClasspath debugUnitTestRuntimeClasspath"))
            assertTrue(gradle.contains("ASTRA_DEPENDENCY_CONFIGURATION_OK"))
            assertFalse(gradle.contains("sh gradlew"))
            val node=pocketDependencyProbeScript(PocketTarget.NODE,"",0,emptyMap(),stage,allocation)
            assertTrue(node.contains("npm ci --offline --ignore-scripts"))
            assertTrue(node.contains(shellQuote(stage.absolutePath)))
            val python=pocketDependencyProbeScript(PocketTarget.PYTHON,"",0,emptyMap(),stage,allocation)
            assertTrue(python.contains("importlib.metadata"))
            assertTrue(python.contains("python -m pip check"))
            val cmake=pocketDependencyProbeScript(PocketTarget.CMAKE,"",0,emptyMap(),stage,allocation)
            assertTrue(cmake.contains("FETCHCONTENT_FULLY_DISCONNECTED=ON"))
        }finally{stage.deleteRecursively()}
    }
}
