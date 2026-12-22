package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class GradleDependencyAlignmentTest {
    @Test fun alignsOnlySupportedQuotedDeclarationsInsideDependenciesBlocks() {
        val app = """
            val sample = "example:x:1"
            // implementation("example:x:42")
            dependencies {
                /* implementation("example:x:50") */
                debugImplementation("example:x:1") // mention example:x:1
                implementation("example:y:6")
                implementation(platform("example:x:90"))
            }
        """.trimIndent()
        val lib = """
            def text = / dependencies { implementation 'example:x:75' } /
            dependencies { implementation 'example:x:2' }
        """.trimIndent()
        val changes = alignGradleLiteralVersions(mapOf("app/build.gradle.kts" to app, "lib/build.gradle" to lib),
            "example:x", "3.4.0")
        assertEquals(2, changes.size)
        assertEquals(app.replace("debugImplementation(\"example:x:1\")", "debugImplementation(\"example:x:3.4.0\")"), changes[0].after)
        assertEquals(lib.replace("implementation 'example:x:2'", "implementation 'example:x:3.4.0'"), changes[1].after)
        assertEquals(app, changes[0].before)
    }

    @Test fun doesNotInventConflictOrPermitDynamicTargetVersion() {
        val old = mapOf("app/build.gradle.kts" to "dependencies { api(\"example:x:1\") }")
        assertTrue(runCatching { alignGradleLiteralVersions(old, "example:x:1", "2") }.isFailure)
        val other = old + ("lib/build.gradle.kts" to "dependencies { api(\"example:x:2\") }")
        assertTrue(runCatching { alignGradleLiteralVersions(other, "example:x", "3.+") }.isFailure)
        assertTrue(runCatching { alignGradleLiteralVersions(other, "example:x", "2-SNAPSHOT") }.isFailure)
        assertEquals(1, alignGradleLiteralVersions(other, "example:x", "2").size)
    }
}
