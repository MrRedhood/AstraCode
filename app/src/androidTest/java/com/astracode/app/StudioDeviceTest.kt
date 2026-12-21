package com.astracode.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.astracode.connectors.*
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import com.astracode.ui.theme.Palette
import com.astracode.ui.theme.WorkspaceAppearance
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class StudioDeviceTest {
    @Test fun deviceBuildCopiesBytesAndOmitsRecoveryFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "phone-build").toFile()
        val archive = File.createTempFile("bundle", ".zip", context.cacheDir)
        try {
            root.resolve("src").mkdirs()
            root.resolve("src/Main.kt").writeText("fun main() = Unit")
            root.resolve(".env").writeText("excluded")
            root.resolve("private.jks").writeText("excluded")
            root.resolve("gradlew").writeText("echo test")
            root.resolve(".astracode-trash").mkdirs()
            root.resolve(".astracode-trash/Old.kt").writeText("deleted")
            FileManagementSystem(root.toPath()).use { storage ->
                val index = EditorCopyIndex()
                runBlocking { snapshotForBuild(storage, archive, index) }
                val project = "project-android_26"
                index.save(root, project)
                val target = CopyTarget("src/Main.kt", "fun main() = Unit")
                EditorCopyIndex.verify(root, project, target, storage)
                val excluded = CopyTarget(".env", "excluded")
                assertTrue(runCatching { EditorCopyIndex.verify(root, project, excluded, storage) }.isFailure)
                root.resolve("src/Main.kt").writeText("val revised = 123")
                assertTrue(runCatching { EditorCopyIndex.verify(root, project, target, storage) }.isFailure)
            }
            ZipFile(archive).use {
                assertEquals(setOf("src/Main.kt", "gradlew"), it.entries().asSequence().map { e -> e.name }.toSet())
            }
        } finally { root.deleteRecursively(); archive.delete() }
    }

    @Test fun compilerLocationsRespectLineEndingsAndColumnBounds() {
        val text = "first\r\nabcdef\n"
        val location = SourceJump("main.cpp", 2, 4)
        assertEquals(10, location.offset(text))
        assertEquals(13, location.copy(column = Int.MAX_VALUE).offset(text))
        assertEquals(14, location.copy(line = 3).offset(text))
        assertNull(location.copy(line = 4).offset(text))
        assertNull(location.copy(line = 0).offset(text))
        assertEquals(0, SourceJump("app.kt", 1, 2).offset("\uD83D\uDEF0"))
    }

    @Test fun localGitCommitsASavedFileOnAndroid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "git-project").toFile()
        try {
            val git = WorkspaceGit(root)
            git.initialize()
            root.resolve("Code.kt").writeText("val a = 1")
            git.stage("Code.kt")
            val hash = git.commit(git.summary(), "Test", "dev@example.org", "Add code")
            assertEquals(hash, git.summary().head)
            assertEquals(emptyList<String>(), git.summary().changed)
        } finally { root.deleteRecursively() }
    }

    @Test fun displayBackupOnlyIncludesValidatedDisplayFields() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("display_test", Context.MODE_PRIVATE)
        prefs.edit().clear().putString("unrelated", "private-value").commit()
        val next = WorkspaceAppearance(Palette.PLUM, 18, wrap = false, keys = false)
        val json = next.encode()
        next.write(prefs, backup = true)
        assertEquals(next, WorkspaceAppearance.read(prefs))
        val old = prefs.getString("previous_appearance", null)!!
        assertFalse(old.contains("private-value"))
        assertEquals(WorkspaceAppearance(), WorkspaceAppearance.decode(old.byteInputStream()))
        assertEquals(next, WorkspaceAppearance.decode(json.byteInputStream()))
        for (bad in listOf(json.replace("18", "80"), json.replace("PLUM", "other"), " ".repeat(9000))) {
            assertTrue(runCatching { WorkspaceAppearance.decode(bad.byteInputStream()) }.isFailure)
        }
        assertEquals("private-value", prefs.getString("unrelated", null))
    }

    @Test fun draftsAreIsolatedAndForgottenWhenDeleted() {
        val drafts = ChatDrafts("first", "a")
        drafts.select("second")
        assertEquals("", drafts.text.value)
        drafts.text.value = "b"
        drafts.select("first")
        assertEquals("a", drafts.text.value)
        drafts.remove("second")
        drafts.select("second")
        assertEquals("", drafts.text.value)
        drafts.restore("first", "old request")
        assertEquals("", drafts.text.value)
        drafts.restore("second", "recovered")
        assertEquals("recovered", drafts.text.value)
        drafts.edited()
        drafts.text.value = ""
        drafts.restore("second", "late")
        assertEquals("", drafts.text.value)
    }

    @Test fun installedSnippetIsUsableAfterReloadAndRemovedOnUninstall() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shelf = ExtensionShelf(context, "snippet-install-test")
        val file = File.createTempFile("test-", ".tmp-demo.code-snippets", context.cacheDir)
        file.writeText("""{"Greeting":{"prefix":"hi","body":"Hello AstraCode","scope":"kotlin"}}""")
        val ext = file.inputStream().use { DeveloperExtensions.parse("demo.code-snippets", it) }
        runBlocking {
            shelf.reload()
            shelf.install(ext,file)
            try {
                assertFalse(shelf.selected(ext))
                shelf.toggle(ext,true)
                val next = ExtensionShelf(context,"snippet-install-test")
                next.reload()
                val snippet = next.active.single { it.id == ext.id }.snippets.single()
                assertTrue(snippet.matches("screen.kt"))
                assertEquals("Hello AstraCode",snippet.expand("").first)
            } finally { shelf.remove(ext) }
            assertFalse(shelf.installed.any { it.id == ext.id })
        }
    }

    @Test fun projectSkillsFollowTheWorkspaceAcrossRestarts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = "skill-" + java.util.UUID.randomUUID()
        val second = "skill-" + java.util.UUID.randomUUID()
        val shelf = ExtensionShelf(context, first)
        val other = ExtensionShelf(context, second)
        try {
            shelf.setProjectSkills(setOf("build-diagnosis", "performance"))
            other.setProjectSkills(emptySet())
            val reopened = ExtensionShelf(context, first)
            assertTrue(reopened.customized)
            assertTrue(reopened.withSkills("check").contains("compiler or toolchain"))
            assertTrue(reopened.withSkills("check").contains("Performance review"))
            assertEquals("check", ExtensionShelf(context, second).withSkills("check"))
            val all = reopened.installed.filter { it.skill != null }.map { it.id }.toSet()
            assertTrue(all.size > 3)
            reopened.setProjectSkills(all)
            assertEquals(all,ExtensionShelf(context,first).skills.map { it.id }.toSet())
            assertTrue(ExtensionShelf(context,second).skills.isEmpty())
            assertTrue(runCatching { reopened.setProjectSkills(setOf("dart")) }.isFailure)
            reopened.setProjectSkills(null)
            assertFalse(ExtensionShelf(context, first).customized)
        } finally {
            shelf.setProjectSkills(null)
            other.setProjectSkills(null)
        }
    }

    @Test fun cliModelsKeepActualIdsAndIgnoreLabelsAndDuplicates() {
        val sample = "Available models\n* model-3-flash (default)\nother-2.0\n  model-3-flash\nvendor-4-pro"
        assertEquals(listOf("model-3-flash", "vendor-4-pro"), agyModelIds(sample))
        val versioned = "model-3.1-flash  vendor-pro-4.5  model-3.1-flash"
        assertEquals(listOf("model-3.1-flash", "vendor-pro-4.5"), agyModelIds(versioned))
    }

    @Test fun mixedTeamLimitsParallelismAndPreservesOtherAnswersWhenOneFails() {
        val route = ChatRoute(com.astracode.connectors.AiProvider.GROQ, "a")
        val team = listOf(ChatAgent("lead", route), ChatAgent("review", route.copy(cli = LocalAgent.ANTIGRAVITY)),
            ChatAgent("test", route.copy(cli = LocalAgent.CODEX)), ChatAgent("debug", route.copy(cli = LocalAgent.DSH)))
        var peak = 0
        var state = emptyList<String>()
        val result = runBlocking {
            compareAgents(team, { updates ->
                peak = maxOf(peak, updates.count { it.endsWith("running") })
                state = updates
            }) {
                kotlinx.coroutines.delay(if (it.role == "lead") 50L else 5L)
                if (it.role == "test") error("Agent unavailable")
                "Reply from " + it.role
            }
        }
        assertEquals(3, peak)
        assertTrue(result.contains("Agent unavailable"))
        assertTrue(result.indexOf("Reply from lead") < result.indexOf("Reply from debug"))
        assertEquals(3, state.count { it.endsWith("done") })
    }

    @Test fun buildHistoryKeepsLastGoodBinaryAndMarksInterruptedWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "build-test-" + java.util.UUID.randomUUID()
        val history = BuildHistory(context, workspace)
        val file = File.createTempFile("debug-", ".apk", context.cacheDir)
        try {
            history.finish(history.start(PhoneBuild.DEBUG), "Completed", file)
            history.finish(history.start(PhoneBuild.TEST), "Failed", null)
            history.start(PhoneBuild.BUNDLE)
            val restored = BuildHistory(context, workspace)
            assertEquals(listOf("Interrupted", "Failed", "Completed"), restored.records.map { it.outcome })
            assertEquals(file, restored.recentArtifact())
            restored.clear()
            assertFalse(file.exists())
        } finally { file.delete() }
    }

    @Test fun extensionListSeparatesIdsFromVersionsAndSkipsDiagnostics() {
        val listing = "loading extensions\nvendor.lang@1.2.3\nvendor.lang@1.2.3\nunknown\nabc.ts@2.0.0-dev"
        assertEquals(listOf("abc.ts" to "2.0.0-dev", "vendor.lang" to "1.2.3"), PhoneRuntime.parseExtensions(listing))
    }

    @Test fun journalRestoresOnlyStatesAndRecognizedToolNames() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val key = "journal-" + java.util.UUID.randomUUID()
        val journal = AgentJournal(context, key)
        try {
            journal.record(com.astracode.connectors.AiAgentAuditEntry(1, "private-agent", "started", "private-prompt", 1L))
            journal.record(com.astracode.connectors.AiAgentAuditEntry(2, "private-id", "tool_started", "read_workspace_file private-file", 2L))
            journal.finish(null)
            val restored = AgentJournal(context, key).read()
            assertEquals(1, restored.length())
            assertFalse(restored.toString().contains("private-"))
            assertTrue(restored.toString().contains("read_workspace_file"))
            assertEquals("Failed", restored.getJSONObject(0).getString("status"))
        } finally { journal.clear() }
    }

    @Test fun startersUseFreshFoldersAndProvideTheGradleWrapper() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (starter in listOf(ProjectStarter.ANDROID, ProjectStarter.CPP, ProjectStarter.WEB, ProjectStarter.NODE)) {
            val root = Files.createTempDirectory(context.cacheDir.toPath(), "starter").toFile()
            try {
                FileManagementSystem(root.toPath()).use { files ->
                    starter.populate(files, context.assets)
                    assertFalse(files.listDirectory().isEmpty())
                    assertTrue(runCatching { starter.populate(files, context.assets) }.isFailure)
                    if (starter == ProjectStarter.ANDROID) {
                        assertTrue(files.readText("app/build.gradle.kts").text.contains("dev.astra.starter.p"))
                        assertTrue(files.readBytes("gradle/wrapper/gradle-wrapper.jar").size > 1024)
                        assertTrue(files.readText("gradlew").text.contains("gradle-wrapper.jar"))
                    }
                }
            } finally { root.deleteRecursively() }
        }
    }

    @Test fun modelChoicesRemainIndependentAcrossThreads() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("route_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val first = ChatRoute(com.astracode.connectors.AiProvider.GROQ, "alpha")
        val second = ChatRoute(com.astracode.connectors.AiProvider.GROQ, "beta", LocalAgent.ANTIGRAVITY)
        first.persist(prefs, "one")
        second.persist(prefs, "two")
        assertEquals(first, ChatRoute.read(prefs, "one"))
        assertEquals(second, ChatRoute.read(prefs, "two"))
        assertEquals(first.model, prefs.getString("model_groq", null))
    }

    @Test fun encryptedProgressSurvivesReopenAndFollowsConversationDeletion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "recovery-" + java.util.UUID.randomUUID()
        val store = AiConversationStore(context)
        val thread = store.createThread(workspace, "Resume sample")
        val request = store.appendMessage(thread.id, AiConversationRole.USER, "Create a file")
        val task = AiAgentTask("task", "Edit", "Edit file", expectedOutput = "source")
        val result = AiWorkspaceProposal("draft", listOf(
            AiWorkspaceFileChange(AiChangeOperation.CREATE, "Main.kt", "private proposal body", "requested"),
        ))
        val run = SavedAgentRun(thread.id, request.id, "Create a file", "original context", "provider",
            "settings", "inputs", AiAgentCheckpoint(listOf(task), mapOf(task.id to result)))
        try {
            val recovery = AiRecovery(store)
            recovery.save(workspace, run)
            recovery.saveDraft(workspace, thread.id, "unfinished draft")
            recovery.saveDraft(workspace, null, "unassigned")
            assertNull(recovery.load(workspace + "-other"))
            assertTrue(runCatching { recovery.save("unrelated", run) }.isFailure)
            store.readableDatabase.rawQuery("SELECT payload FROM ai_recovery WHERE workspace_id=?", arrayOf(workspace))
                .use { rows ->
                    assertEquals(3, rows.count)
                    while (rows.moveToNext()) {
                        val bytes = rows.getBlob(0).decodeToString()
                        assertFalse(bytes.contains("private proposal body"))
                        assertFalse(bytes.contains("unfinished draft"))
                    }
                }
            store.close()
            AiConversationStore(context).use { reopened ->
                val restored = AiRecovery(reopened)
                assertEquals(run, restored.load(workspace))
                assertEquals("unfinished draft", restored.draft(workspace, thread.id))
                restored.saveDraft(workspace, thread.id, "password=example-value-for-test")
                assertNull(restored.draft(workspace, thread.id))
                restored.saveDraft(workspace, thread.id, "new draft")
                restored.discard(workspace, request.id + 1)
                assertNotNull(restored.load(workspace))
                reopened.removeMessagesFrom(thread.id, request.id)
                assertNull(restored.load(workspace))
                assertTrue(runCatching { restored.save(workspace, run) }.isFailure)
                reopened.deleteThread(thread.id)
                assertNull(restored.draft(workspace, thread.id))
                assertEquals("unassigned", restored.draft(workspace, null))
            }
        } finally {
            AiRecovery(store).clearDrafts(workspace)
            if (store.getThread(thread.id) != null) store.deleteThread(thread.id)
            store.close()
        }
    }
}
