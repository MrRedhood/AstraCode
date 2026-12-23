package com.astracode.connectors

import org.json.JSONArray
import org.json.JSONObject

enum class AiToolPermission {
    READ_WORKSPACE_CONTEXT,
}

data class AiToolDefinition(
    val name: String,
    val description: String,
    val permission: AiToolPermission,
    val parameters: JSONObject,
)

data class AiToolCall(
    val id: String,
    val name: String,
    val arguments: JSONObject,
)

data class AiToolResult(
    val callId: String,
    val name: String,
    val content: String,
    val succeeded: Boolean,
    val quarantined: Boolean = false,
)

/**
 * The model receives only read-only tools over the bounded context that the
 * user already selected for this request. No shell, network, writes or deletes.
 */
class AiToolRegistry(
    files: List<WorkspaceFileSnapshot>,
    allowedToolNames: Set<String> = DEFAULT_TOOL_NAMES,
) {
    private val snapshots = files.associateBy { it.path }
    private val allowedNames = allowedToolNames.toSet()

    private val allDefinitions: List<AiToolDefinition> = listOf(
        AiToolDefinition(
            name = "list_workspace_files",
            description = "List file paths already included in this request's safe workspace context.",
            permission = AiToolPermission.READ_WORKSPACE_CONTEXT,
            parameters = objectSchema(JSONObject(), emptyList()),
        ),
        AiToolDefinition(
            name = "read_workspace_file",
            description = "Read a file from the safe workspace context by its exact workspace-relative path.",
            permission = AiToolPermission.READ_WORKSPACE_CONTEXT,
            parameters = objectSchema(
                JSONObject().put(
                    "path",
                    JSONObject().put("type", "string").put("description", "Exact workspace-relative file path"),
                ),
                listOf("path"),
            ),
        ),
        AiToolDefinition(
            name = "outline_workspace_file",
            description = "Find likely symbol declarations and their line numbers in one selected source file.",
            permission = AiToolPermission.READ_WORKSPACE_CONTEXT,
            parameters = objectSchema(JSONObject().put("path", JSONObject().put("type", "string")), listOf("path")),
        ),
        AiToolDefinition(
            name = "list_workspace_dependencies",
            description = "Show dependency declaration lines from selected Gradle, npm, Cargo, Python or Flutter manifests.",
            permission = AiToolPermission.READ_WORKSPACE_CONTEXT,
            parameters = objectSchema(JSONObject(), emptyList()),
        ),
        AiToolDefinition(
            name = "search_workspace_files",
            description = "Search text inside the safe workspace context. Returns a limited set of matching lines.",
            permission = AiToolPermission.READ_WORKSPACE_CONTEXT,
            parameters = objectSchema(
                JSONObject().put(
                    "query",
                    JSONObject().put("type", "string").put("description", "Text to search for"),
                ),
                listOf("query"),
            ),
        ),
    )

    init {
        require(allowedToolNames.all { allowed ->
            allDefinitions.any { it.name == allowed }
        }) {
            "An agent profile requested an unknown workspace tool"
        }
    }

    val definitions: List<AiToolDefinition> =
        allDefinitions.filter { it.name in allowedToolNames }

    fun execute(call: AiToolCall): AiToolResult {
        return try {
            require(call.name in allowedNames) {
                "This tool is not permitted by the active agent profile"
            }
            val result = when (call.name) {
                "list_workspace_files" -> {
                    requireExactKeys(call.arguments, emptySet())
                    listFiles()
                }
                "outline_workspace_file" -> {
                    requireExactKeys(call.arguments, setOf("path"))
                    val path = call.arguments.getString("path")
                    validateWorkspacePath(path)
                    val file = requireNotNull(snapshots[path]) { "Select that file first" }
                    collectLines(listOf(file)) { _, line -> DECLARATION.containsMatchIn(line) }
                }
                "list_workspace_dependencies" -> {
                    requireExactKeys(call.arguments, emptySet())
                    collectLines(snapshots.values.sortedBy { it.path }, ::isDependency)
                }
                "read_workspace_file" -> readFile(call.arguments)
                "search_workspace_files" -> searchFiles(call.arguments)
                else -> throw IllegalArgumentException("This tool is not available")
            }
            val inspected = when (call.name) {
                "read_workspace_file" -> snapshots[call.arguments.optString("path")]?.let { it.path + "\n" + it.content }.orEmpty()
                else -> result
            }
            if (ExternalInstructionGuard.detect(inspected).isNotEmpty())
                AiToolResult(call.id,call.name,JSONObject().put("error",ExternalInstructionGuard.NOTICE).toString(),false,true)
            else AiToolResult(call.id, call.name, result, true)
        } catch (error: Exception) {
            AiToolResult(
                call.id,
                call.name,
                JSONObject().put("error", error.message ?: "Tool execution failed").toString(),
                false,
            )
        }
    }

    private fun listFiles(): String {
        val paths = JSONArray()
        snapshots.keys.sorted().take(MAX_LISTED_PATHS).forEach { paths.put(it) }
        return JSONObject()
            .put("files", paths)
            .put("truncated", snapshots.size > MAX_LISTED_PATHS)
            .toString()
    }

    private fun readFile(arguments: JSONObject): String {
        requireExactKeys(arguments, setOf("path"))
        val path = arguments.getString("path")
        validateWorkspacePath(path)
        val file = snapshots[path] ?: throw IllegalArgumentException(
            "That file is outside the approved context or was not included in this request",
        )
        val bytes = file.content.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_TOOL_FILE_BYTES) { "The requested file exceeds the tool output limit" }
        return JSONObject().put("path", path).put("content", file.content).toString()
    }

    private fun searchFiles(arguments: JSONObject): String {
        requireExactKeys(arguments, setOf("query"))
        val query = arguments.getString("query").trim()
        require(query.length in 2..MAX_SEARCH_QUERY_LENGTH) {
            "Search query must contain 2 to " + MAX_SEARCH_QUERY_LENGTH + " characters"
        }
        return collectLines(snapshots.values.sortedBy { it.path }) { _, line ->
            line.contains(query, ignoreCase = true)
        }.let { JSONObject(it).put("query", query).toString() }
    }

    private fun isDependency(path: String, line: String): Boolean {
        val content = line.trim()
        if (content.isEmpty() || content.startsWith("#") || content.startsWith("//")) return false
        return when (path.substringAfterLast('/')) {
            "build.gradle", "build.gradle.kts" -> GRADLE.containsMatchIn(content)
            "requirements.txt" -> content.first().isLetterOrDigit()
            "pubspec.yaml" -> line.startsWith("  ") && ':' in content
            "package.json" -> content.startsWith('"') && ':' in content && content.substringAfter(':').trim().startsWith('"')
            "Cargo.toml", "pyproject.toml", "libs.versions.toml" -> '=' in content || content.startsWith('"')
            else -> false
        }
    }

    private fun collectLines(
        files: List<WorkspaceFileSnapshot>, include: (String, String) -> Boolean,
    ): String {
        val results = JSONArray()
        var count = 0
        var truncated = false
        search@ for (file in files) {
            for ((lineNumber, line) in file.content.lineSequence().withIndex()) {
                if (!include(file.path, line)) continue
                if (count == MAX_SEARCH_RESULTS) {
                    truncated = true
                    break@search
                }
                results.put(
                    JSONObject()
                        .put("path", file.path)
                        .put("line", lineNumber + 1)
                        .put("text", line.take(MAX_RESULT_LINE_CHARS)),
                )
                count++
            }
        }
        return JSONObject()
            .put("matches", results)
            .put("truncated", truncated)
            .toString()
    }

    private fun validateWorkspacePath(path: String) {
        require(path.isNotBlank() && path.length <= MAX_PATH_CHARS)
        require(!path.startsWith("/") && !path.contains('\\') && !path.contains('\u0000'))
        require(path.split('/').none { it.isBlank() || it == "." || it == ".." })
        require(!path.split('/').any { it.equals(".git", true) || it.startsWith(".astracode", true) })
    }

    private fun requireExactKeys(value: JSONObject, expected: Set<String>) {
        val keys = value.keys().asSequence().toSet()
        require(keys == expected) { "Tool arguments do not match the declared schema" }
    }

    private fun objectSchema(properties: JSONObject, required: List<String>): JSONObject {
        val requiredArray = JSONArray()
        required.forEach { requiredArray.put(it) }
        return JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", requiredArray)
            .put("additionalProperties", false)
    }

    companion object {
        val DEFAULT_TOOL_NAMES: Set<String> = setOf(
            "list_workspace_files",
            "read_workspace_file",
            "search_workspace_files",
            "outline_workspace_file",
            "list_workspace_dependencies",
        )

        private val DECLARATION = Regex(
            """^\s*(?:(?:override|public|private|internal|protected|open|data|inline|suspend|abstract|final|static|export|default|async|pub)\s+)*(?:class|fun|function|def|fn|interface|object|enum|struct|trait|typealias|type|record|protocol)\s+"""
        )
        private val GRADLE = Regex("""^(?:[a-zA-Z]*[iI]mplementation|api|runtimeOnly|compileOnly|kapt|ksp|classpath|id|alias)[\s(]""")

        private const val MAX_LISTED_PATHS = 200
        private const val MAX_TOOL_FILE_BYTES = 64 * 1024
        private const val MAX_SEARCH_QUERY_LENGTH = 200
        private const val MAX_SEARCH_RESULTS = 40
        private const val MAX_RESULT_LINE_CHARS = 500
        private const val MAX_PATH_CHARS = 512
    }
}
