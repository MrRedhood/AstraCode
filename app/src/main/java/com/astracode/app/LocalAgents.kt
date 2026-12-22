package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.*
import com.astracode.filesystem.*
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*
import org.json.JSONObject

internal data class AgentRecipe(val name: String, val purpose: String, val recipe: String) {
    fun calls(argument: String): List<ToolCall> {
        val lines = recipe.lines().filter { it.isNotBlank() }
        require(lines.size in 1..6) { "Use one to six steps" }
        return lines.map { line ->
            val text = line.trim()
            val tool = ChatTool.entries.find { it.name == text.substringBefore(' ').uppercase() }
            require(tool != null && tool in recipeTools) { "Unknown or nested agent step" }
            val template = text.substringAfter(' ', "").trim()
            val input = template.substringBefore(" => ").replace("{input}", argument)
            val call = JSONObject().put("name", tool.name).put("input", input)
            if (" => " in template) call.put("replacement",template.substringAfter(" => ").replace("{input}", argument))
            requireNotNull(ToolCall.parse("ASTRA_TOOL $call")) { "Check the input for " + tool.label }
        }
    }
}

internal val recipeTools get() = ChatTool.entries - setOf(ChatTool.RECALL, ChatTool.AGENT, ChatTool.DELEGATE, ChatTool.SAVE_AGENT,
    ChatTool.SAVE_SKILL, ChatTool.IMPORT_SKILLS, ChatTool.CATALOG)

internal val specialists = listOf(
    AgentRecipe("Planner","Goal → project-specific plan and checks","LIST"),
    AgentRecipe("Navigator","Folder path or blank for project root","LIST {input}"),
    AgentRecipe("Reader","Relative path to a text file","READ {input}"),
    AgentRecipe("Code search","Literal to find in project sources","FIND {input}"),
    AgentRecipe("Debugger","Diagnose the latest build log","BUILD"),
    AgentRecipe("Dependencies","Find dependency files in the project","MANIFESTS"),
    AgentRecipe("Tester","Run Gradle unit tests in the terminal folder","TERMINAL sh gradlew test"),
    AgentRecipe("Android builder","Assemble the debug APK in the terminal folder","TERMINAL sh gradlew assembleDebug"),
    AgentRecipe("Terminal","Bash command in the terminal folder","TERMINAL {input}"),
    AgentRecipe("Git reviewer","Inspect working tree and diff summary","TERMINAL git status --short && git diff --stat"),
    AgentRecipe("Archive analyst","Inspect an APK, ZIP or JAR path without executing it","INSPECT {input}"),
    AgentRecipe("Web search","Search terms · online","SEARCH {input}"),
    AgentRecipe("Web scraper","Public HTTPS URL → page text · online","WEB {input}"),
    AgentRecipe("Code reviewer","Source path → flagged lines and complexity hints","READ {input}"),
    AgentRecipe("Toolchain","Package names · online terminal profile","INSTALL {input}")
)

internal fun AgentRecipe.analyze(input: String, data: String): String = when (name) {
    "Planner" -> {
        val check = when {
            "gradlew" in data -> "sh gradlew test"
            "pubspec.yaml" in data -> "flutter analyze and flutter test"
            "package.json" in data -> "the test script in package.json"
            "Cargo.toml" in data -> "cargo test"
            "go.mod" in data -> "go test ./..."
            "pyproject.toml" in data -> "python -m pytest"
            else -> "the project's documented test command"
        }
        val roots = data.lines().filter { it.endsWith("/") }.take(8).joinToString().ifEmpty { "project root" }
        "Goal · " + input.ifBlank { "Review this workspace" } +
            "\n1. Locate the affected code under $roots and trace its callers." +
            "\n2. Reproduce the issue with a focused test. Change the smallest affected component." +
            "\n3. Run $check and review the diff.\nWorkspace\n$data"
    }
    "Debugger" -> {
        val issues = data.lines().filter { it.contains(Regex("(?i)error|exception|failed|^e:|caused by|not found")) }
        val cause = issues.lastOrNull { it.contains("caused by", true) } ?: issues.firstOrNull()
        val hint = when {
            cause == null -> "No error marker found in the build excerpt."
            cause.contains("unresolved",true) -> "Check the import, module dependency and source set at the first failing reference."
            cause.contains("not found",true) -> "Check the working directory, tool installation and PATH."
            cause.contains("java",true) -> "Compare the JDK version with the wrapper and configured toolchain."
            else -> "Trace the first project frame and rerun the failing task with its stack trace."
        }
        listOfNotNull(cause,hint,issues.take(10).joinToString("\n").ifBlank { data }).joinToString("\n")
    }
    "Code reviewer" -> {
        val lines = data.lines()
        val hits = lines.mapIndexedNotNull { i, line ->
            val reason = when {
                "TODO" in line || "FIXME" in line -> "unfinished work"
                "!!" in line -> "check nullability"
                "Thread.sleep(" in line || "runBlocking" in line -> "check blocking call"
                line.length > 180 -> "long line"
                line.takeWhile { it == ' ' }.length >= 28 -> "deep nesting"
                else -> null
            }
            reason?.let { "$input:" + (i + 1) + " · " + it }
        }
        "Scanned " + lines.size + " lines · " + hits.size + " review hints\n" + hits.take(40).joinToString("\n")
    }
    else -> data
}

internal suspend fun agentWorkspaceTool(storage: WorkspaceStorage, call: ToolCall): String {
    if (call.tool == ChatTool.INSPECT) {
        val path = call.input
        WorkspaceSafety.validatePath(path)
        require(path.substringAfterLast('.').lowercase() in setOf("apk","zip","jar","aar","aab"))
        val entry = requireNotNull(findWorkspaceEntry(storage, path))
        require(entry.type == FileEntryType.FILE && entry.sizeBytes in 1L..25L*1024*1024) { "Choose an archive up to 25 MiB" }
        return archiveInventory(storage.readBytes(path))
    }
    val files = requireNotNull(chatSnapshot(storage)) { "Cannot scan this project within 20,000 entries" }
    if (call.tool == ChatTool.MANIFESTS) {
        val names = setOf("package.json","pubspec.yaml","build.gradle","build.gradle.kts","Cargo.toml",
            "pom.xml","libs.versions.toml","requirements.txt","pyproject.toml","go.mod","Gemfile","composer.json")
        return files.keys.filter { it.substringAfterLast('/') in names }.sorted().take(100)
            .joinToString("\n").ifBlank { "No supported manifests found" }
    }
    require(call.tool == ChatTool.FIND)
    var remaining = 4L * 1024 * 1024
    var scanned = 0
    val hits = mutableListOf<String>()
    for ((path, file) in files) {
        currentCoroutineContext().ensureActive()
        if (hits.size >= 60 || scanned >= 500) break
        if (!isAiWorkspaceTextFile(path) || file.sizeBytes !in 1..minOf(remaining, 98304L)) continue
        val content = try { storage.readText(path).text } catch (_: java.io.IOException) { continue }
        remaining -= file.sizeBytes
        scanned++
        content.lineSequence().forEachIndexed { index, line ->
            if (hits.size < 60 && line.contains(call.input, true)) hits += path + ":" + (index + 1) + " " +
                AiSecretRedactor.redact(line).content.take(180)
        }
    }
    return "Scanned $scanned of " + files.size + " files · up to 60 matches\n" + hits.joinToString("\n")
}

internal suspend fun archiveInventory(bytes: ByteArray): String {
    // Bound decompression even for entries with an unknown or misleading declared length.
    val names = mutableListOf<String>()
    val buffer = ByteArray(8192)
    var expanded = 0L
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        while (true) {
            val item = zip.nextEntry ?: break
            require(names.size < 10000 && item.name.length <= 512) { "Too many or oversized entries" }
            names += item.name
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = zip.read(buffer)
                if (count < 0) break
                expanded += count
                require(expanded <= 128L*1024*1024) { "Expanded archive exceeds 128 MiB" }
            }
        }
    }
    require(names.isNotEmpty()) { "Empty or unsupported archive" }
    val sections = names.groupingBy { it.substringBefore('/') }.eachCount()
    val code = names.filter { it.endsWith(".dex") || it.endsWith(".so") || it.endsWith("Manifest.xml") || it.endsWith(".MF") }
    return "ZIP · " + names.size + " entries · $expanded bytes expanded\n" +
        sections.entries.take(30).joinToString() + "\n" + (code + names.take(40)).distinct().take(100).joinToString("\n")
}

internal fun ChatAccess?.agent(name: String) =
    (this?.shelf?.library?.agents ?: specialists).find { it.name.equals(name, true) }
