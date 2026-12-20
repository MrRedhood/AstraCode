package com.astracode.connectors

import java.util.Base64
import org.json.JSONObject

data class SkillDocument(val path: String, val content: ByteArray)

/** Resolve each document by the immutable blob ID from a single tree snapshot. */
object GitHubSkills {
    fun load(repository: String, selection: String, get: (String) -> String,
             save: (SkillDocument) -> Boolean): String {
        val repo = requireNotNull(ProjectClone.githubUrl(repository)) { "Enter owner/repository or its GitHub URL" }
            .removePrefix("https://github.com/").removeSuffix(".git")
        val root = "repos/$repo/git"
        val snapshot = JSONObject(get("$root/trees/HEAD?recursive=1"))
        require(!snapshot.optBoolean("truncated")) { "Repository tree too large. Import a local SKILL.md instead." }
        val tree = snapshot.getJSONArray("tree")
        val docs = buildList {
            for (index in 0 until tree.length()) {
                val entry = tree.getJSONObject(index)
                val path = entry.getString("path")
                if (entry.optString("mode") !in setOf("100644", "100755") ||
                    !path.substringAfterLast('/').equals("SKILL.md", true)) continue
                add(entry)
            }
        }
        val selected = if (selection.trim().equals("all", true)) docs else
            selection.split(',').map { requested ->
                val key = requested.trim().trimEnd('/')
                require(key.isNotBlank()) { "Enter a folder name, SKILL.md path or all" }
                docs.singleOrNull {
                    val path = it.getString("path")
                    val folder = path.substringBeforeLast('/', "")
                    path.equals(key, true) || folder.equals(key, true) || folder.substringAfterLast('/').equals(key, true)
                } ?: error("No unique match for $key. Available paths: " +
                    docs.take(30).joinToString { it.getString("path") }.take(1200))
            }.distinct()
        require(selected.isNotEmpty()) { "No SKILL.md documents found" }
        require(selected.size <= 100) { "Choose up to 100 skills per import by folder or path" }
        var added = 0
        var duplicates = 0
        val failed = mutableListOf<String>()
        for (entry in selected) {
            val path = entry.getString("path")
            try {
                val id = entry.getString("sha")
                require(id.matches(Regex("[a-f0-9]{40}"))) { "Invalid blob ID" }
                require(entry.getLong("size") in 1L..65536L) { "Document exceeds 64 KiB" }
                val data = JSONObject(get("$root/blobs/$id"))
                require(data.getString("sha") == id && data.getString("encoding") == "base64")
                val content = Base64.getMimeDecoder().decode(data.getString("content"))
                require(content.size.toLong() == entry.getLong("size"))
                if (save(SkillDocument(path, content))) added++ else duplicates++
            } catch (e: java.util.concurrent.CancellationException) { throw e }
            catch (e: Exception) { failed += path + " · " + e.message.orEmpty().take(120) }
        }
        return "Installed $added · Already installed $duplicates · Failed " + failed.size +
            if (failed.isEmpty()) "" else "\n" + failed.take(10).joinToString("\n")
    }
}
