package com.astracode.app

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MissionTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun workerSharesOnlyTransitiveDependenciesFromPriorWaves() {
        val first = Assignment("base", listOf("Base.kt"))
        val unrelated = Assignment("unrelated", listOf("Unrelated.kt"))
        val second = Assignment("depends on base", listOf("Second.kt"), setOf(1))
        val third = Assignment("depends on second", listOf("Third.kt"), setOf(3))
        val plan = listOf(first, unrelated, second, third)
        val edits = listOf(Revision("Base.kt", null, "base"), Revision("Unrelated.kt", null, "hidden"),
            Revision("Second.kt", null, "second"))
        assertEquals(listOf("Base.kt", "Second.kt"), dependencyChanges(plan, third, edits).map { it.path })
        assertTrue(dependencyChanges(plan, unrelated, edits).isEmpty())
    }

    @Test fun workerOverlayRejectsUnownedAndOversizedOutput() {
        val task = Assignment("base", listOf("Base.kt"))
        val sources = mapOf("Base.kt" to "old")
        val overlay = stageAssignment(task, sources, org.json.JSONObject().put("Base.kt", "new"))
        assertEquals(listOf(Revision("Base.kt", "old", "new")), overlay)
        assertEquals("old", sources["Base.kt"])
        assertTrue(runCatching {
            stageAssignment(task, sources, org.json.JSONObject().put("Other.kt", "refused"))
        }.isFailure)
        assertTrue(runCatching {
            stageAssignment(task, sources, org.json.JSONObject().put("Base.kt", "界".repeat(24_000)))
        }.isFailure)
    }

    @Test fun checkpointRetainsQueueDecisionsEvidenceAndBudgets() {
        val state = MissionState(MissionSpec(GoalTarget.BUNDLE,true,true,true,"Tap Next\nExpect Done","demo","works offline"),
            "Create a store","project",MissionPhase.IMPLEMENT,1,"{}",1,mapOf("a/File.kt" to "one\ntwo"),
            "hash","missing dependency",listOf("tested","failed"),true,6,2,301,true,"build","test",mapOf("demo.apk" to "abc"))
        assertEquals(state,MissionState.restore(state.snapshot()))
        assertNull(MissionState.restore(emptyMap()))
        assertTrue(runCatching { MissionState.restore(state.snapshot() - "identity") }.isFailure)
        val budget = TaskBudget(state.commands,state.tokens)
        assertTrue(runCatching { budget.command(2) }.isFailure)
        assertTrue(runCatching { budget.account("x",301) }.isFailure)
    }

    @Test fun automaticRestartRequiresOptInAndNeverReplaysCommands() {
        val legacy = MissionState(MissionSpec(resume = true),"goal","identity")
        assertFalse(legacy.copy(phase=MissionPhase.PLAN).canResumeAutomatically)
        val s = legacy.copy(authorProvenanceId="a".repeat(32),usageJournalRequired=true)
        assertEquals(listOf(MissionPhase.PLAN,MissionPhase.IMPLEMENT),
            MissionPhase.entries.filter { s.copy(phase = it).canResumeAutomatically })
        assertFalse(s.copy(phase = MissionPhase.PLAN,running = false).canResumeAutomatically)
        assertFalse(s.copy(phase = MissionPhase.PLAN,spec = MissionSpec()).canResumeAutomatically)
    }

    @Test fun androidCommandsTargetOneModuleAndUseProjectWrapper() {
        val spec = MissionSpec(GoalTarget.BUNDLE,device = true,module = "mobile")
        val (build,test) = spec.commands(true,"","")
        assertTrue(build.startsWith("sh gradlew "))
        assertTrue(build.endsWith(":mobile:assembleDebug :mobile:bundleDebug"))
        assertTrue(test.endsWith(":mobile:testDebugUnitTest"))
        assertFalse("gradle" in spec.packages(true))
        assertEquals("android-tools",spec.packages(false)["adb"])
        assertTrue(runCatching { spec.copy(module = "app; exit").commands(true,"","") }.isFailure)
    }

    @Test fun eachTargetHasIndependentSetupAndTests() {
        assertEquals("npm test",MissionSpec(GoalTarget.NODE).commands(false,"","").second)
        assertEquals("python",MissionSpec(GoalTarget.PYTHON).packages(false)["python"])
        assertEquals("compile" to "check",MissionSpec(GoalTarget.CUSTOM).commands(false,"compile","check"))
    }

    @Test fun retryOnlyRecognizedDependencyFailures() {
        val build = MissionSpec().commands(true,"","").first
        assertEquals(build+" --refresh-dependencies",dependencyRetry(build,"Could not resolve artifact"))
        assertNull(dependencyRetry(build,"Could not download - forbidden 403"))
        assertNull(dependencyRetry(build,"Compilation error"))
        assertNull(dependencyRetry("custom","Could not resolve"))
        assertTrue(dependencyRetry(MissionSpec(GoalTarget.NODE).commands(false,"","").first,"EINTEGRITY")!!.startsWith("npm cache verify"))
    }

    @Test fun projectHashDetectsPathAndContentChangesRegardlessOfOrdering() {
        val files = mapOf("b.kt" to "two","a.kt" to "one")
        assertEquals(sourceFingerprint(files),sourceFingerprint(files.toSortedMap()))
        assertNotEquals(sourceFingerprint(files),sourceFingerprint(files + ("b.kt" to "other")))
        assertNotEquals(sourceFingerprint(files),sourceFingerprint(files - "a.kt" + ("c.kt" to "one")))
    }

    @Test fun stepsRequireAnAssertionAndRejectExtraActions() {
        val spec = MissionSpec(device = true,journey = "Tap Next\nExpect Ready")
        spec.validate()
        for (bad in listOf("Tap Next","Type secret\nExpect OK","Tap Next\n".repeat(10)+"Expect OK")) {
            assertTrue(runCatching { spec.copy(journey = bad).validate() }.isFailure)
        }
    }

    @Test fun proposedStepsCannotExecuteShellOrSkipAssertions() {
        val spec = MissionSpec(device = true,suggestChecks = true)
        assertEquals("Tap Details\nExpect Home",spec.proposedChecks("""{"steps":["Tap Details","Expect Home"]}"""))
        for (bad in listOf("""{"steps":["Shell reboot","Expect Done"]}""","""{"steps":["Tap OK"]}""","""{"steps":[]}""")) {
            assertTrue(runCatching { spec.proposedChecks(bad) }.isFailure)
        }
        assertTrue(runCatching { MissionSpec().proposedChecks("""{"steps":["Expect OK"]}""") }.isFailure)
    }

    @Test fun installedArtifactEvidenceRequiresOneSafeStandalonePathAndOneDigest() {
        val path = "/data/app/~~base==/org.test-r2/base.apk"
        val hash = "a".repeat(64)
        assertEquals(path, installedDeviceApkPath("Exit 0\npackage:$path\n"))
        assertEquals(hash, deviceApkDigest("Exit 0\n$hash  $path\n"))
        assertNull(installedDeviceApkPath("Exit 0\npackage:$path\npackage:/data/app/org.test/split.apk"))
        assertNull(installedDeviceApkPath("Exit 0\npackage:/data/app/../../private/base.apk"))
        assertNull(installedDeviceApkPath("Exit 0\npackage:/sdcard/app/base.apk"))
        assertNull(deviceApkDigest("Exit 0\n$hash  $path\n$hash  unexpected"))
        assertNull(deviceApkDigest("Exit 0\nnot a digest"))
    }

    @Test fun deviceMatchRequiresUniqueEnabledTargetInTestedApp() {
        val node = """<node text="Next" package="org.test" enabled="true" password="false" bounds="[10,20][30,40]"/>"""
        fun find(tree: String) = visibleTarget(tree,"org.test","Next")
        assertEquals(TapPoint(20,30),find(node))
        assertNull(find(node.replace("org.test","org.other")))
        assertNull(find(node.replace("false","true")))
        assertNull(find(node.replace("true","false")))
        assertNull(find(node + node.replace("30,40","50,80")))
    }

    @Test fun androidRequiresFreshPassingTests() {
        val root = temp.root.canonicalFile
        val file = File(root,"app/build/test-results/testDebugUnitTest/TEST-Demo.xml")
        file.parentFile.mkdirs()
        fun report() = testReport(root,"app",System.currentTimeMillis())
        assertTrue(runCatching { report() }.isFailure)
        val passing = """<testsuite name="Demo" tests="3" skipped="1" failures="0" errors="0"/>"""
        file.writeText(passing)
        assertEquals(2,report())
        assertTrue(file.setLastModified(1000))
        assertTrue(runCatching { report() }.isFailure)
        for (bad in listOf(passing.replace("tests=\"3\"","tests=\"1\""),passing.replace("failures=\"0\"","failures=\"1\""),"empty")) {
            file.writeText(bad)
            assertTrue(runCatching { report() }.isFailure)
        }
    }

    @Test fun exportStagesOnlyExactBytesBeforeDestinationIsNeeded() = runBlocking {
        val root = temp.newFolder("artifact-project")
        val cache = temp.newFolder("artifact-cache")
        val relative = "app/build/outputs/apk/debug/app-debug.apk"
        val artifact = File(root, relative).apply { parentFile.mkdirs(); writeText("artifact v1") }
        val expected = artifact.inputStream().use { digestStream(it) }
        val staged = stageVerifiedArtifact(root, relative, expected, cache)
        artifact.writeText("changed after staging")
        assertEquals("artifact v1", staged.readText())
        assertTrue(staged.delete())
        assertTrue(runCatching { stageVerifiedArtifact(root, relative, expected, cache) }.isFailure)
        assertEquals(0, cache.listFiles().orEmpty().size)
    }

    @Test fun bundleAndExportChecksRejectChangedFiles() {
        val root = temp.root.canonicalFile
        val path = "app/build/outputs/bundle/debug/app-debug.aab"
        val file = File(root,path)
        file.parentFile.mkdirs()
        fun write(vararg names: String) {
            ZipOutputStream(file.outputStream()).use { zip ->
                for (name in names) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(42)
                    zip.closeEntry()
                }
            }
        }
        write("base/manifest/AndroidManifest.xml")
        runBlocking { assertTrue(runCatching { checkBundle(file) }.isFailure) }
        write("BundleConfig.pb","base/manifest/AndroidManifest.xml")
        runBlocking { checkBundle(file) }
        val digest = contentId(file.readBytes())
        runBlocking {
            assertEquals(file,verifiedArtifact(root,path,digest))
            file.appendText("changed")
            assertTrue(runCatching { verifiedArtifact(root,path,digest) }.isFailure)
            assertTrue(runCatching { verifiedArtifact(root,"../debug/app-debug.aab",digest) }.isFailure)
        }
    }
}
