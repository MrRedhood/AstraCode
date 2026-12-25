package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectSetupTest {
    @Test fun everyExistingTemplateRetainsItsStarter() {
        ProjectStarter.entries.forEach { starter ->
            val setup = ProjectSetup.fromStarter(starter)
            assertTrue(starter.name, setup.valid)
            assertEquals(starter, setup.starter)
        }
    }

    @Test fun frameworkSuggestionsAndIndependentChoicesNeverSelectWrongStarter() {
        val web = ProjectSetup().chooseFramework("web")
        assertEquals("html", web.language)
        assertEquals("web", web.target)
        assertEquals(ProjectStarter.WEB, web.starter)
        assertEquals(ProjectStarter.EMPTY, web.copy(target = "android-phone").starter)
        assertEquals(ProjectStarter.EMPTY, web.copy(language = "python").starter)
        val android = ProjectSetup().chooseFramework("android")
        assertEquals(ProjectStarter.ANDROID, android.copy(target = "android-tablet").starter)
        assertEquals(ProjectStarter.EMPTY, android.copy(target = "wear").starter)
        assertEquals(ProjectStarter.EMPTY, android.copy(target = "ios").starter)
        val flutter = android.chooseFramework("flutter")
        assertEquals("dart", flutter.language)
        assertTrue(flutter.hint.contains("Planning-only"))
        assertEquals(ProjectStarter.EMPTY, flutter.starter)
        val flask = ProjectSetup().chooseFramework("flask")
        assertEquals(ProjectStarter.PYTHON, flask.starter)
        assertEquals(ProjectStarter.EMPTY, flask.copy(target = "wear").starter)
    }

    @Test fun terminalGuardChecksExactFilesAgainBeforeStartingGenerator() {
        org.junit.Assume.assumeTrue(System.getProperty("os.name").lowercase().contains("linux"))
        val root = java.nio.file.Files.createTempDirectory("starter-plan-guard").toFile()
        val expected = mapOf(PROJECT_META_PATH to "metadata\n", "README.md" to "original guide\n")
        val guard = FrameworkStarterGuard(expected)
        fun run(): Int {
            val proc = ProcessBuilder("sh", "-c", guard.shellPrelude() + "printf started > started")
                .directory(root).redirectErrorStream(true).start()
            proc.inputStream.bufferedReader().use { it.readText() }
            return proc.waitFor()
        }
        try {
            expected.forEach { (path, body) -> root.resolve(path).writeText(body) }
            assertEquals(0, run())
            assertTrue(root.resolve("started").delete())
            // Equal-length editing is also refused before running any generator.
            root.resolve("README.md").writeText("modified guide\n")
            assertEquals(29, run())
            assertFalse(root.resolve("started").exists())
            root.resolve("README.md").writeText(expected.getValue("README.md"))
            root.resolve(".unrelated").writeText("private")
            assertEquals(29, run())
            assertFalse(root.resolve("started").exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun anyCustomChoiceMustBeNonblankAndBounded() {
        val setup = ProjectSetup().chooseFramework(PROJECT_OTHER)
            .copy(language = PROJECT_OTHER, target = PROJECT_OTHER)
        assertFalse(setup.valid)
        val complete = setup.copy(customFramework = "Own SDK", customLanguage = "My language", customTarget = "My device")
        assertTrue(complete.valid)
        assertEquals("Own SDK", complete.frameworkLabel)
        assertEquals("My language", complete.languageLabel)
        assertEquals("My device", complete.targetLabel)
        assertEquals(ProjectStarter.EMPTY, complete.starter)
        assertFalse(complete.copy(customFramework = " ").valid)
        assertFalse(complete.copy(customTarget = "a".repeat(81)).valid)
        assertFalse(complete.copy(customLanguage = "bad\nvalue").valid)
        assertFalse(complete.copy(target = "unknown-id").valid)
    }
}
