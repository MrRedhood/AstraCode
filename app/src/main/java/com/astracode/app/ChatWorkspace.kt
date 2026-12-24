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
internal fun changeChatFile(storage: WorkspaceStorage, call: ToolCall, preview: ((String)->Unit)? = null):String =
    changeChatFile(storage,call,preview,expectedBridge=null)

internal fun changeChatFile(storage: WorkspaceStorage, call: ToolCall, preview: ((String)->Unit)? = null,expectedBridge:ManualWebBaseline?): String {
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
    if(expectedBridge!=null){
        checkManualWebBaseline(call,expectedBridge)
        check(manualWebFileBaseline(storage,path)==expectedBridge){"File changed since review; nothing modified."}
    }
    if (call.tool != ChatTool.CREATE) {
        check(findWorkspaceEntry(storage, path)?.type == FileEntryType.FILE) { "File not found: $path" }
    }
    return when (call.tool) {
        ChatTool.CREATE -> {
            if(expectedBridge!=null){
                WorkspaceSafety.writeVerified(storage,path,call.replacement.toByteArray(Charsets.UTF_8),replaceExisting=false)
                preview?.let{emitMutationPreview(path,null,call.replacement,false,it)}
                return "Created "+path
            }
            prepare(path)
            val saved = storage.writeText(path, call.replacement)
            if (preview != null) emitMutationPreview(path,null,saved.persistedText,false,preview)
            "Created $path"
        }
        ChatTool.WRITE -> {
            require(isAiWorkspaceTextFile(path)) { "Choose a project text file" }
            val old = if(expectedBridge!=null)requireNotNull(readIntegrityText(storage,path)) else storage.readTextFresh(path).text
            check(!AiSecretRedactor.redact(old).wasRedacted) { "File contains protected credentials" }
            if(expectedBridge!=null){
                val bytes=old.toByteArray(Charsets.UTF_8)
                check(contentId(bytes)==expectedBridge.digest&&bytes.size==expectedBridge.bytes){"File changed since review; nothing modified."}
                WorkspaceSafety.writeVerified(storage,path,call.replacement.toByteArray(Charsets.UTF_8))
                preview?.let{emitMutationPreview(path,old,call.replacement,false,it)}
                return "Updated "+path
            }
            val saved = storage.writeText(path, call.replacement)
            if (preview != null) emitMutationPreview(path,old,saved.persistedText,false,preview)
            "Updated $path"
        }
        ChatTool.MOVE -> {
            val destination = checked(call.replacement)
            prepare(destination)
            storage.move(path, destination, replaceExisting = false)
            "Moved $path to $destination"
        }
        ChatTool.DELETE -> {
            if(expectedBridge!=null){
                val bytes=requireNotNull(readIntegrityText(storage,path)).toByteArray(Charsets.UTF_8)
                check(contentId(bytes)==expectedBridge.digest&&bytes.size==expectedBridge.bytes){"File changed since review; nothing moved."}
                WorkspaceSafety.moveToTrash(storage,path,expectedBytes=bytes)
            }else WorkspaceSafety.moveToTrash(storage, path)
            "Moved $path to Trash"
        }
        else -> error("Expected a file change")
    }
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
