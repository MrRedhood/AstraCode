package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class GradleMigrationTest {
    @Test fun scopedLiteralPluginVersionsAndInheritedDeclarations() {
        val root="""
plugins {
    id("com.android.application") version "8.5.0" apply false
    kotlin("android") version "2.0.0" apply false
}
// id("com.android.application") version "old"
""".trimIndent()
        val settings="""
pluginManagement {
    plugins { id 'com.android.application' version '8.5.0' }
}
""".trimIndent()
        val module="""plugins { id("com.android.application") }"""
        val files=mapOf("build.gradle.kts" to root,"settings.gradle" to settings,"app/build.gradle.kts" to module)
        val changed=previewGradlePluginMigration(files,"com.android.application","8.6.0")
        assertEquals(setOf("build.gradle.kts","settings.gradle"),changed.map{it.path}.toSet())
        assertTrue(changed.first{it.path=="build.gradle.kts"}.after!!.contains("version \"8.6.0\" apply false"))
        assertTrue(changed.first{it.path=="build.gradle.kts"}.after!!.contains("kotlin(\"android\") version \"2.0.0\""))
        assertTrue(changed.first{it.path=="settings.gradle"}.after!!.contains("version '8.6.0'"))
        val kotlin=previewGradlePluginMigration(files,"org.jetbrains.kotlin.android","2.1.0")
        assertTrue(kotlin.single().after!!.contains("kotlin(\"android\") version \"2.1.0\""))
        assertTrue(runCatching { previewGradlePluginMigration(mapOf("build.gradle.kts" to
            """plugins { id("com.android.application") version libs.versions.agp.get() }"""),"com.android.application","8.6.0") }.isFailure)
        assertTrue(runCatching { previewGradlePluginMigration(files,"com.android.application","latest.release") }.isFailure)
    }
    @Test fun catalogEditsOneVersionLiteralAndPreservesOtherSectionsAndEol() {
        val before="[versions]\r\nagp = \"8.5.0\" # comment\r\n[plugins]\r\nagp = { id = \"x\", version.ref = \"agp\" }\r\n"
        val change=previewCatalogVersionMigration("gradle/libs.versions.toml",before,"agp","8.6.0")
        assertEquals(before.replace("8.5.0","8.6.0"),change.after)
        assertTrue(runCatching { previewCatalogVersionMigration("gradle/libs.versions.toml","[versions]\nagp={strictly=\"8.5.0\"}","agp","8.6.0") }.isFailure)
        assertTrue(runCatching { previewCatalogVersionMigration("gradle/libs.versions.toml","[versions]\nagp=\"8.5.0\"\nagp=\"8.5.1\"","agp","8.6.0") }.isFailure)
    }
    @Test fun wrapperDistributionKeepsTypeAndRequiresChecksumOnOfficialPinnedHost() {
        val source="distributionBase=GRADLE_USER_HOME\r\ndistributionUrl=https\\://services.gradle.org/distributions/gradle-8.5-all.zip\r\nnetworkTimeout=10000\r\n"
        val sha="a".repeat(64)
        assertEquals("all",officialWrapperType(source))
        assertEquals("https://downloads.gradle.org/distributions/gradle-8.6-all.zip.sha256",wrapperChecksumEndpoint("8.6","all"))
        val updated=requireNotNull(previewWrapperDistributionMigration(source,"8.6",sha).after)
        assertTrue(updated.contains("gradle-8.6-all.zip\r\n"))
        assertTrue(updated.contains("distributionSha256Sum=$sha\r\n"))
        assertTrue(updated.contains("networkTimeout=10000\r\n"))
        val changed=requireNotNull(previewWrapperDistributionMigration(updated,"8.7","b".repeat(64)).after)
        assertEquals(1,changed.lineSequence().count{it.startsWith("distributionSha256Sum=")})
        assertTrue(runCatching { previewWrapperDistributionMigration(source.replace("services.gradle.org","example.org"),"8.6",sha) }.isFailure)
        assertTrue(runCatching { previewWrapperDistributionMigration(source,"8.6","bad") }.isFailure)
        assertTrue(runCatching { previewWrapperDistributionMigration(source,"8.+",sha) }.isFailure)
    }
}
