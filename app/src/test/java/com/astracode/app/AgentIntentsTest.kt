package com.astracode.app

import com.astracode.connectors.*
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class AgentIntentsTest {
    @Test fun onlyUnambiguousCompleteResponsesBecomeActions() {
        val run = "Run this:\n```bash\nsh gradlew test\n```"
        assertEquals(ToolCall(ChatTool.TERMINAL,"sh gradlew test"),AgentIntents.parse(run))
        assertEquals(ToolCall(ChatTool.SKILL,"Android"),AgentIntents.parse("Use skill: Android"))
        assertEquals(ToolCall(ChatTool.CREATE,"src/Home.kt","val home = 4\n"),
            AgentIntents.parse("Save this as `src/Home.kt`:\n```kotlin\nval home = 4\n```"))
        for (bad in listOf("Example\n$run","$run\n$run","$run\nDone","Run this: rm -rf .",
            "Run this:\n```bash\necho partial","Use skill: x\nRun this:", "Read file: ../x.kt",
            "Read file: .env","File: /src/Home.kt\n```\nx\n```","Update file: key.properties\n```\nx\n```"))
            assertNull(bad,AgentIntents.parse(bad))
    }

    @Test fun managementAppFlowUsesTheRealFilesystemAndShell() {
        val root = Files.createTempDirectory("management")
        val actions = mutableListOf<MessageActivity>()
        try {
            FileManagementSystem(root).use { storage ->
                val host = ChatAccess(null,root.toString(),{ call ->
                    if (call.tool == ChatTool.READ) storage.readText(call.input).text
                    else changeChatFile(storage,call)
                },{},command = { command,_ ->
                    val process = ProcessBuilder("sh","-c",command).directory(root.toFile()).redirectErrorStream(true).start()
                    val text = process.inputStream.bufferedReader().use { it.readText() }
                    "Exit " + process.waitFor() + "\n" + text
                })
                val tools = setOf(ChatTool.READ,ChatTool.CREATE,ChatTool.WRITE,ChatTool.TERMINAL)
                val verify = "Run this:\n```bash\ngrep -q Inventory app/index.html || { echo missing; exit 1; }\necho verified\n```"
                var turn = 0
                val result = runBlocking {
                    toolTurn("Build an app for management",tools,"Qwen",host,{ _,_,_ -> error("unexpected approval") },
                        { actions += it },permissions = ChatPermissions(AccessLevel.FULL),directives = true) { input ->
                        assertTrue(input.contains("Build an app for management"))
                        when (++turn) {
                            1 -> {
                                assertTrue(input.contains("All file paths are project-relative."))
                                assertTrue(input.contains("Create file: relative/path"))
                                "Create file: app/index.html\n```html\n<h1>Manager</h1>\n```"
                            }
                            2 -> { assertTrue(input.contains("Created app")); verify }
                            3 -> { assertTrue(input.contains("missing")); "Read file: app/index.html" }
                            4 -> { assertTrue(input.contains("Manager")); "Update file: app/index.html\n```html\n<h1>Inventory</h1>\n```" }
                            5 -> { assertTrue(input.contains("Updated app")); verify }
                            6 -> { assertTrue(input.contains("verified")); "Inventory check passed." }
                            else -> error("Unexpected call")
                        }
                    }
                }
                assertEquals("Inventory check passed.",result)
                assertEquals("<h1>Inventory</h1>",storage.readText("app/index.html").text.trim())
                assertEquals(listOf(true,false,true,true,true),actions.map { it.succeeded })
                runBlocking {
                    for (allowed in listOf(tools,emptySet())) {
                        toolTurn("review",allowed,"DeepSeek",host,{ _,_,_ -> false },{ fail() },directives = true) { verify }
                    }
                }
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun signingBackupsStayOutOfContextAndBuildCopies() {
        val root = Files.createTempDirectory("backups")
        val archive = Files.createTempFile("snapshot",".zip")
        try {
            for (name in listOf("upload.base64.txt","KEY.BASE64.TXT","upload.p12","keystore.properties")) {
                assertFalse(isAiWorkspaceTextFile(name))
                assertNull(AgentIntents.parse("Read file: $name"))
                Files.write(root.resolve(name),byteArrayOf(1))
            }
            Files.write(root.resolve("readme.txt"),byteArrayOf(2))
            FileManagementSystem(root).use { storage -> runBlocking { snapshotForBuild(storage, archive.toFile()) } }
            java.util.zip.ZipFile(archive.toFile()).use { zip ->
                assertEquals(listOf("readme.txt"),zip.entries().asSequence().map { it.name }.toList())
            }
        } finally { root.toFile().deleteRecursively(); Files.deleteIfExists(archive) }
    }

    @Test fun cleanupTargetsOnlyOldLocalBuildEntries() {
        val home = Files.createTempDirectory("cache").toFile()
        try {
            val cache = home.resolve(".gradle/caches/build-cache-1").apply { mkdirs() }
            val old = cache.resolve("a".repeat(32)).apply { writeText("old"); setLastModified(100000) }
            cache.resolve("b".repeat(32)).writeText("new")
            cache.resolve("build-cache-1.lock").apply { writeText(""); setLastModified(100000) }
            Files.createSymbolicLink(cache.resolve("c".repeat(32)).toPath(),old.toPath())
            assertEquals(listOf(old),staleBuildEntries(home,System.currentTimeMillis()))
        } finally { home.deleteRecursively() }
    }

    @Test fun diagnosticInputsAreBoundedAndLiteral() {
        val files = mapOf("app/build.gradle.kts" to """dependencies {
            implementation("dev.sample:ui:1.0")
            implementation(project(":core"))
            // implementation("ignored:library:3")
        }""")
        assertEquals("dev.sample:ui",dependencies(files).single().artifact)
        assertTrue(dependencyGraph(files).contains("→ :core"))
        assertThrows(IllegalArgumentException::class.java) { deviceScript("app.id && echo no","Logcat") }
        assertTrue(deviceScript("app.id","Logcat").contains("--pid="))
        assertTrue(deviceScript("app.id","Smoke test").contains("screencap"))
        val (left,right) = splitDiff("@@ -1 +1 @@\n-old\n+new\n+more\n end")
        assertTrue(left.contains("-old"))
        assertTrue(right.contains("+new"))
        assertEquals(left.lines().size,right.lines().size)
    }

    @Test fun rollBackOnlyWhatThisRunWrote() {
        val changes = RunEdits()
        changes.record(listOf(Revision("a.kt","v1","v2"),Revision("new.kt",null,"v1")))
        changes.record(listOf(Revision("a.kt","v2","v3")))
        assertEquals(listOf(Revision("a.kt","v3","v1"),Revision("new.kt","v1",null)),changes.rollback())
        assertThrows(IllegalStateException::class.java) { changes.verify(listOf(Revision("a.kt","another edit","v4"))) }
    }
}
