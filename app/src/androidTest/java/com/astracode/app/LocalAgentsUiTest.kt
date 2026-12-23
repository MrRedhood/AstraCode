package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.*
import com.astracode.filesystem.FileManagementSystem
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LocalAgentsUiTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun specialistRecipesValidateAndRestartWithRealCommands() {
        assertEquals(15, specialists.size)
        assertEquals(15, specialists.map { it.name }.distinct().size)
        specialists.forEach { assertTrue(it.calls("example").isNotEmpty()) }
        assertTrue(runCatching { AgentRecipe("Loop","test","AGENT Loop").calls("") }.isFailure)
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "local-run").toFile()
        try {
            val runner = TermuxShell.get(context).runner(root)
            var commands = 0
            val access = ChatAccess(null,root.path,{ error("wrong handler") },{},command = { script,_ ->
                commands++
                val result = runner.execute(script)
                "Exit " + result.exitCode + "\n" + result.standardOutput
            })
            val records = mutableListOf<MessageActivity>()
            val run = ToolCall(ChatTool.AGENT,"Terminal","printf again")
            val all = ChatTool.entries.toSet()
            val full = ChatPermissions(AccessLevel.FULL)
            fun session(tools: Set<ChatTool>, policy: ChatPermissions) =
                ToolSession(tools,"testing",access,{ _,_,_ -> false },{ records.add(it) },policy,{})
            runBlocking {
                assertFalse(session(all - ChatTool.TERMINAL,full).run(run)!!.ok)
                assertNull(session(all,ChatPermissions(AccessLevel.CUSTOM,setOf(Grant.READ))).run(run))
                assertEquals(0,commands)
                val active = session(all,full)
                assertFalse(active.run(run.copy(replacement = "exit 3"))!!.ok)
                repeat(2) { assertTrue(active.run(run)!!.text.contains("again")) }
                assertEquals(3,commands)
                assertEquals(2,records.count { it.kind == ActivityKind.TASK && it.succeeded })
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun generatedPackPersistsButDoesNotEnableAnExtensionWithoutUserChoice() = runBlocking {
        val id = java.util.UUID.randomUUID().toString()
        val draft = SnippetPluginDraft(SnippetTemplate.KotlinTest, "Generated test", "test-" + id.take(8))
        val shelf = ExtensionShelf(context, id)
        shelf.reload()
        try {
            shelf.installGenerated(draft, context.cacheDir)
            val reopened = ExtensionShelf(context, id)
            reopened.reload()
            val item = reopened.installed.single { it.snippets.any { snippet -> snippet.prefix == draft.prefix } }
            assertFalse(reopened.selected(item))
            reopened.toggle(item,true)
            val snippet = reopened.active.flatMap { it.snippets }.single { it.prefix == draft.prefix }
            assertTrue(snippet.expand("").first.contains("@Test fun example"))
        } finally {
            shelf.reload()
            shelf.installed.firstOrNull { it.snippets.any { snippet -> snippet.prefix == draft.prefix } }
                ?.let { shelf.remove(it) }
        }
    }

    @Test fun projectDecisionsReopenOnlyInTheirOwnWorkspace() {
        val id = java.util.UUID.randomUUID().toString()
        val memory = ProjectDecisionMemory(context, id)
        val note = memory.save("Keep Kotlin and Gradle pinned")
        try {
            assertEquals(listOf(note), ProjectDecisionMemory(context, id).list())
            assertTrue(ProjectDecisionMemory(context, id + "-other").list().isEmpty())
            assertEquals(note, memory.save(note.text))
            assertEquals(listOf(note.text), matchingProjectDecisions(memory.list(), "Gradle configuration"))
            memory.remove(note.id)
            assertTrue(ProjectDecisionMemory(context, id).list().isEmpty())
        } finally {
            memory.remove(note.id)
        }
    }

    @Test fun editedAndRestoredAgentRevisionsRequireFreshTrustInEveryWorkspace() {
        val id = "Test " + java.util.UUID.randomUUID()
        val first = AgentLibrary(context, id)
        try {
            first.save(id, "Original\nLIST")
            val original = first.agents.single { it.name == id }
            val second = AgentLibrary(context, id + " Other")
            first.trust(original, true)
            second.trust(original, true)
            assertTrue(second.automatic(original))
            first.save(id, "Changed\nREAD {input}", replace = original)
            val changed = first.agents.single { it.name == id }
            assertFalse(first.automatic(changed))
            assertFalse(second.automatic(original))
            assertEquals(listOf(original), first.history(changed))
            first.restore(changed, original)
            val reopened = AgentLibrary(context, id)
            assertEquals(original, reopened.agents.single { it.name == id })
            assertFalse(reopened.automatic(original))
            assertFalse(second.automatic(original))
            assertEquals(listOf(changed), reopened.history(original))
        } finally {
            first.agents.firstOrNull { it.name == id }?.let { first.remove(it) }
        }
    }

    @Test fun assistantCanSaveReadAndRunRecipesAfterReopening() {
        val id = "Test " + java.util.UUID.randomUUID()
        val shelf = ExtensionShelf(context,id)
        fun session(source: ExtensionShelf) = ToolSession(ChatTool.entries.toSet(), "test",
            ChatAccess(null,"test",{ "sample-file.kt" },{},shelf = source),
            { _,_,_ -> false },{}, ChatPermissions(AccessLevel.FULL),{})
        runBlocking {
            try {
                val first = session(shelf)
                assertTrue(first.run(ToolCall(ChatTool.SAVE_SKILL,id,"Use the existing layout."))!!.ok)
                assertTrue(first.run(ToolCall(ChatTool.SAVE_AGENT,id,"Report\nSKILL $id\nLIST"))!!.ok)
                val reopened = ExtensionShelf(context,id)
                reopened.reload()
                assertNull(session(reopened).run(ToolCall(ChatTool.AGENT,id)))
                val saved = reopened.library.agents.single { it.name == id }
                reopened.library.trust(saved,true)
                assertFalse(ExtensionShelf(context,id + "-other").library.automatic(saved))
                val skill = reopened.installed.single { it.name == id && it.skill != null }
                // A saved recipe being trusted does not select its private skill.
                assertFalse(reopened.selected(skill))
                val notSelected = session(reopened).run(ToolCall(ChatTool.AGENT,id))!!
                assertFalse(notSelected.ok)
                assertFalse("existing layout" in notSelected.text)
                reopened.setProjectSkills(setOf(skill.id))
                val selected = ExtensionShelf(context,id).also { it.reload() }
                val result = session(selected).run(ToolCall(ChatTool.AGENT,id))!!
                assertTrue(result.text, result.ok && "existing layout" in result.text && "sample-file.kt" in result.text)
                assertFalse(ExtensionShelf(context,id + "-other").also { it.reload() }.selected(skill))
                selected.setProjectSkills(null)
                assertEquals(59, DeveloperExtensions.bundled.count { it.skill != null })
            } finally {
                shelf.library.agents.find { it.name == id }?.let { shelf.library.remove(it) }
                shelf.installed.find { it.name == id }?.let { shelf.remove(it) }
            }
        }
    }

    @Test fun delegationReturnsChildResultAndCannotDelegateRecursively() {
        var round = 0
        val access = ChatAccess(null,"project",{ "verified-source" },{})
        val result = runBlocking {
            toolTurn("review",setOf(ChatTool.DELEGATE,ChatTool.READ),"test",access,
                { _,_,_ -> true },{}) { prompt ->
                when (++round) {
                    1 -> """ASTRA_TOOL {"name":"DELEGATE","input":"Reader","replacement":"inspect file.kt"}"""
                    2 -> {
                        assertFalse("DELEGATE" in prompt)
                        """ASTRA_TOOL {"name":"READ","input":"file.kt"}"""
                    }
                    3 -> { assertTrue("verified-source" in prompt); "child-result" }
                    4 -> { assertTrue("child-result" in prompt); "complete" }
                    else -> error("Unexpected turn")
                }
            }
        }
        assertEquals("complete",result)
    }

    @Test fun sourceSearchSkipsCredentialsAndArchiveInspectionDoesNotExtract() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"analysis")
        try {
            FileManagementSystem(root).use { storage ->
                storage.writeText("Demo.kt","val needle = 1")
                storage.writeText(".env","needle")
                val bytes = ByteArrayOutputStream()
                ZipOutputStream(bytes).use { zip ->
                    listOf("classes.dex","lib/arm/libDemo.so","outside.txt").forEach {
                        zip.putNextEntry(ZipEntry(it))
                        zip.write(byteArrayOf(1))
                        zip.closeEntry()
                    }
                }
                storage.writeBytes("sample.apk",bytes.toByteArray())
                runBlocking {
                    val found = agentWorkspaceTool(storage, ToolCall(ChatTool.FIND,"needle"))
                    assertTrue("Demo.kt:1" in found && ".env" !in found)
                    val report = agentWorkspaceTool(storage, ToolCall(ChatTool.INSPECT,"sample.apk"))
                    assertTrue("classes.dex" in report && "libDemo.so" in report)
                    assertFalse(storage.exists("outside.txt"))
                }
            }
        } finally { root.toFile().deleteRecursively() }
    }
}
