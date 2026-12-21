package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety

/** Only a complete, unambiguous instruction is executable. Never scan prose for shell snippets. */
internal object AgentIntents {
    private val run = Regex("""(?i)(?:run this(?: command)?|execute this|command):""")
    private val file = Regex("""(?i)(create file|update file|modify file|save this as|file)\s*:?\s+(.+?)\s*:?""")
    private val simple = Regex("""(?i)(read file|use skill):\s+([^\r\n]+)""")
    private val shell = setOf("```", "```sh", "```bash", "```shell", "```zsh")

    private fun path(raw: String): String? {
        val name = raw.trim().removeSurrounding("`")
        if (name.length !in 1..240 || name.any { it.isISOControl() || it in "`:<>\"|?*" }) return null
        if (runCatching { WorkspaceSafety.validatePath(name) }.isFailure || !isAiWorkspaceTextFile(name)) return null
        return name
    }

    fun parse(text: String): ToolCall? {
        if (text.length > 132000 || text.any { it == '\u0000' || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) return null
        val value = text.trim().replace("\r\n","\n")
        val header = value.substringBefore('\n').trim().removeSurrounding("**")
        simple.matchEntire(value)?.let { match ->
            val name = match.groupValues[2].trim().removeSurrounding("`")
            if (name.isBlank() || name.length > 240 || name.any(Char::isISOControl)) return null
            return if (match.groupValues[1].startsWith("read",true)) ToolCall(ChatTool.READ,path(name) ?: return null)
                else ToolCall(ChatTool.SKILL,name)
        }
        val body = value.substringAfter('\n',"").trim()
        val fence = body.substringBefore('\n')
        if (!fence.matches(Regex("```[a-zA-Z0-9_+.-]*")) || !body.endsWith("\n```")) return null
        val code = body.substringAfter('\n').removeSuffix("```")
        if (code.isBlank() || code.lineSequence().any { it.trimStart().startsWith("```") }) return null
        if (run.matches(header)) {
            if (fence.lowercase() !in shell || code.length > 6000) return null
            return ToolCall(ChatTool.TERMINAL,code.removeSuffix("\n"))
        }
        val match = file.matchEntire(header) ?: return null
        val target = path(match.groupValues[2]) ?: return null
        val tool = if (match.groupValues[1].lowercase() in setOf("modify file","update file")) ChatTool.WRITE else ChatTool.CREATE
        return ToolCall(tool,target,code)
    }

    fun guide(tools: Set<ChatTool>) = buildString {
        if (tools.isEmpty()) return@buildString
        appendLine("For an implementation request, do the work with enabled tools. Inspect the existing workspace first. Never ask the user to paste code or run routine commands.")
        appendLine("Choose exact workspace-relative paths, required skills and build/test commands yourself. Request ONE action at a time. Wait for the result, then choose the next action. Fix failed checks before declaring success.")
        appendLine("Use ASTRA_TOOL as described above, or reply with only one of the following directives. For file and command directives put one complete fenced code block immediately below the directive.")
        if (ChatTool.CREATE in tools) appendLine("Create file: relative/path.kt")
        if (ChatTool.WRITE in tools) {
            appendLine("Read first. Supply the complete new contents in the code block after this header:")
            appendLine("Update file: relative/path.kt")
        }
        if (ChatTool.READ in tools) appendLine("Read file: relative/path.kt")
        if (ChatTool.SKILL in tools) appendLine("Use skill: exact skill name")
        if (ChatTool.TERMINAL in tools) {
            appendLine("Put a bash code block on the line after this header:")
            appendLine("Run this:")
        }
        appendLine("For explanations and examples, use ordinary prose. End with a short report of saved paths, checks, and any remaining failures. Never repeat a completed action.")
    }
}
