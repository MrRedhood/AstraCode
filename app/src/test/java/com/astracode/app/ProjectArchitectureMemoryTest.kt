package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectArchitectureMemoryTest {
    @Test fun reportsSafeStructureAndIntentionallyOmitsHiddenAndCredentialPaths() {
        val sample = indexProjectArchitecture(listOf("app/build.gradle.kts","app/src/main/AndroidManifest.xml",
            "app/src/main/java/Screen.kt","app/src/test/java/ScreenTest.kt",".git/config","vendor/project/build.gradle",
            "private/release.keystore","../escaped/unsafe.kt"),100)
        val contents = sample.facts.joinToString("\n")
        assertTrue(contents.contains("Eligible project files: 4."))
        assertTrue(contents.contains("recognized build files: app."))
        assertTrue(contents.contains("Files in conventional test directories: 1."))
        assertFalse(contents.contains("ScreenTest"))
        assertFalse(contents.contains("private"))
        assertEquals(sample,ProjectArchitecture.restore(sample.record()))
        assertTrue(projectArchitectureContext(sample,"Build the Android project").contains("Android manifests: 1."))
        assertEquals("",projectArchitectureContext(sample,"Tell me a joke"))
    }
}
