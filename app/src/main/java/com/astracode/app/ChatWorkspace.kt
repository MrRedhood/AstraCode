package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.MessageActivity
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage

internal fun isSigningMaterial(path: String): Boolean {
    val name = path.substringAfterLast('/').lowercase()
    return name in setOf("key.properties","keystore.properties") ||
        listOf(".p12",".jks",".keystore",".pfx",".base64.txt").any(name::endsWith)
}

/** Direct tools work with both private projects and Android's document tree. */
internal fun changeChatFile(storage: WorkspaceStorage, call: ToolCall, preview: ((String)->Unit)? = null): String {
    fun checked(path: String): String {
        WorkspaceSafety.validatePath(path)
        require(!isSigningMaterial(path)) { "Manage signing material in Release signing" }
        require(path.length <= 240 && !AiSecretRedactor.redact(path).wasRedacted &&
            path.split('/').none { it.equals(".git", true) || it.equals(".astracode", true) }) {
            "Choose a regular project path up to 240 characters."
        }
        return path
    }
    fun prepare(target: String) {
        check(!storage.exists(target)) { "Already exists: $target" }
        var parent = ""
        for (part in target.split('/').dropLast(1)) {
            val next = if (parent.isEmpty()) part else "$parent/$part"
            if (!storage.exists(next)) storage.createDirectory(next)
            else check(storage.listDirectory(parent).any { it.path == next && it.type == FileEntryType.DIRECTORY }) {
                "Not a folder: $next"
            }
            parent = next
        }
    }
    val path = checked(call.input)
    if (call.tool != ChatTool.CREATE) {
        check(findWorkspaceEntry(storage, path)?.type == FileEntryType.FILE) { "File not found: $path" }
    }
    return when (call.tool) {
        ChatTool.CREATE -> {
            prepare(path)
            val saved = storage.writeTextIfAbsent(path, call.replacement)
            if (preview != null) emitMutationPreview(saved.path,null,saved.persistedText,false,preview)
            "Created ${saved.path}"
        }
        ChatTool.WRITE -> {
            require(isAiWorkspaceTextFile(path)) { "Choose a project text file" }
            val old = storage.readTextFresh(path)
            check(!AiSecretRedactor.redact(old.text).wasRedacted) { "File contains protected credentials" }
            // Do not overwrite a competing edit between fresh inspection and publication.
            // For adapters without an exact saved-byte receipt, fail closed rather than
            // treating decoded text/size/timestamp as an equivalent byte baseline.
            val expected = checkNotNull(old.sourceSha256) { "Could not verify saved file bytes. Read the file again before editing." }
            val saved = storage.writeTextIfUnchanged(path,call.replacement,expected)
            if (preview != null) emitMutationPreview(path,old.text,saved.persistedText,false,preview)
            "Updated $path"
        }
        ChatTool.MOVE -> {
            val destination = checked(call.replacement)
            prepare(destination)
            storage.move(path, destination, replaceExisting = false)
            "Moved $path to $destination"
        }
        ChatTool.DELETE -> {
            WorkspaceSafety.moveToTrash(storage, path)
            "Moved $path to Trash"
        }
        else -> error("Expected a file change")
    }
}

/** Accept the root aliases models use and the exact trailing slash returned by LIST.
 * Only the root of the selected workspace is exposed, never the OS root. */
internal fun chatListPath(input: String): String {
    val path = if (input in setOf("",".","/","./")) "" else input.removeSuffix("/")
    // Reject absolute paths even when removing a trailing slash; only "/" is a root alias.
    require(!input.startsWith("/") || input=="/") { "Choose a project-relative folder." }
    require(isSafeWorkspaceRelativePath(path,allowEmpty=true) && chatVisibleDirectory(path)) { "Invalid or protected workspace-relative folder." }
    return path
}

// Reuse the file-tool visibility rule for directory segments without reading a file.
private fun chatVisibleDirectory(path:String):Boolean = path.isEmpty() || isAiWorkspaceTextFile("$path/preview.txt")

internal fun listChatProjectFiles(storage:WorkspaceStorage,input:String):String {
    val path=chatListPath(input)
    val entries=storage.listDirectory(path).asSequence().filter {
        !WorkspaceSafety.isReservedPath(it.path) &&
            ((it.type == FileEntryType.DIRECTORY && chatVisibleDirectory(it.path)) ||
                (it.type == FileEntryType.FILE && isAiWorkspaceTextFile(it.path)))
    }.take(101).toList()
    if(entries.isEmpty())return "The connected project folder is empty or has no visible project files."
    return entries.take(100).joinToString("\n"){
        it.path+if(it.type==FileEntryType.DIRECTORY)"/" else ""
    }+if(entries.size>100)"\n[More entries exist; list a subfolder or use source search.]" else ""
}

// Compare regular file metadata instead of guessing a command's effects from its text.
// Never follow links or scan package caches. An incomplete scan cannot prove a deletion.
internal fun chatSnapshot(storage: WorkspaceStorage): Map<String, FileEntry>? {
    val queue = ArrayDeque<String>()
    queue.add("")
    val entries = mutableMapOf<String, FileEntry>()
    var remaining = 20000
    while (queue.isNotEmpty()) {
        val folder = queue.removeFirst()
        val children = runCatching { storage.listDirectory(folder) }.getOrNull() ?: return null
        for (entry in children) {
            if (--remaining < 0) return null
            if (WorkspaceSafety.isReservedPath(entry.path)) continue
            when (entry.type) {
                FileEntryType.DIRECTORY -> if (entry.name !in setOf(".git", ".gradle", ".idea", ".dart_tool",
                        "node_modules", "build", "dist", ".next", ".venv", "__pycache__")) queue.add(entry.path)
                FileEntryType.FILE -> entries[entry.path] = entry
                else -> Unit
            }
        }
    }
    return entries
}

internal fun chatChanges(before: Map<String, FileEntry>?, after: Map<String, FileEntry>?): List<MessageActivity> {
    if (before == null || after == null)
        return listOf(MessageActivity(ActivityKind.OTHER, "Could not scan all project files", succeeded = false))
    return buildList {
        after.forEach { (path, file) ->
            val old = before[path]
            if (old == null) add(MessageActivity(ActivityKind.CREATED, path))
            else if (old.modifiedAt != file.modifiedAt || old.sizeBytes != file.sizeBytes)
                add(MessageActivity(ActivityKind.EDITED, path))
        }
        for (path in before.keys - after.keys) add(MessageActivity(ActivityKind.DELETED, path))
    }
}
