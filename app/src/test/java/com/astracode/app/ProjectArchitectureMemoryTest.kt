package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectArchitectureMemoryTest {
    @Test fun storesOnlyBoundedSupportedDirectDependencyEvidence() {
        val build = "app/build.gradle.kts"
        val snapshot = indexProjectArchitecture(listOf(build,"other/build.gradle.kts","vendor/build.gradle.kts"),101,
            mapOf(build to """
                dependencies {
                    implementation("org.example:client:1.2.3")
                    // implementation("org.example:ignored:9.9")
                    implementation(libs.alias)
                }
            """.trimIndent(), "vendor/build.gradle.kts" to """dependencies { implementation("vendor:ignored:1") }"""))
        val facts = snapshot.facts.joinToString("\n")
        assertTrue(facts.contains("1 of 2 scripts; 1 distinct coordinates"))
        assertTrue(facts.contains("Observed direct Gradle dependency: org.example:client:1.2.3"))
        assertFalse(facts.contains("ignored"))
        assertFalse(facts.contains("libs.alias"))
        assertEquals(snapshot,ProjectArchitecture.restore(snapshot.record()))
        assertTrue(projectArchitectureContext(snapshot,"Which dependencies does this project use?").contains("org.example:client:1.2.3"))
    }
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
