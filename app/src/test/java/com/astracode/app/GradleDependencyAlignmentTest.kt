package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class GradleDependencyAlignmentTest {
    @Test fun sdkMigrationChangesOnlyDirectAndroidLiteralsAndPreservesMinAndOtherScopes() {
        val original = """
            val note = "compileSdk = 19"
            // targetSdk = 18
            android {
                compileSdk = 33
                defaultConfig {
                    minSdk = 26
                    targetSdk = 32
                }
                productFlavors { create("demo") { targetSdk = 31 } }
            }
        """.trimIndent()
        val result = previewAndroidSdkMigration("app/build.gradle.kts",original,36,35)
        assertEquals(original,result.before)
        assertEquals(original.replace("compileSdk = 33","compileSdk = 36").replace("targetSdk = 32","targetSdk = 35"),result.after)
        val groovy = "android { compileSdkVersion 33; defaultConfig { minSdkVersion 26; targetSdkVersion(32) } }"
        assertEquals(groovy.replace("Version 33","Version 36").replace("Version(32)","Version(35)"),
            previewAndroidSdkMigration("app/build.gradle",groovy,36,35).after)
    }

    @Test fun sdkMigrationRejectsUnknownComputedAmbiguousAndDowngradeValues() {
        val old = "android { compileSdk = 33; defaultConfig { minSdk = 26; targetSdk = 32 } }"
        assertTrue(runCatching { previewAndroidSdkMigration("app/build.gradle.kts",old,34,35) }.isFailure)
        assertTrue(runCatching { previewAndroidSdkMigration("app/build.gradle.kts",old,32,31) }.isFailure)
        assertTrue(runCatching { previewAndroidSdkMigration("app/build.gradle.kts",old.replace("33","libs.versions.sdk.get()"),36,35) }.isFailure)
        assertTrue(runCatching { previewAndroidSdkMigration("app/build.gradle.kts",old.replace("33","33 + 1"),36,35) }.isFailure)
        assertTrue(runCatching { previewAndroidSdkMigration("app/build.gradle.kts",old.replace("33","33\n+ 1"),36,35) }.isFailure)
        assertTrue(runCatching { previewAndroidSdkMigration("app/build.gradle.kts",old.replace("33","33\n to 34"),36,35) }.isFailure)
        assertTrue(runCatching { previewAndroidSdkMigration("app/build.gradle.kts",old.replace("33;","33; compileSdk = 34;"),36,35) }.isFailure)
        assertTrue(runCatching { previewAndroidSdkMigration("app/build.gradle.kts",old.replace("minSdk = 26;",""),36,35) }.isFailure)
    }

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
