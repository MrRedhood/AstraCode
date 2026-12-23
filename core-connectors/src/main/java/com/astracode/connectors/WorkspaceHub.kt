package com.astracode.connectors

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

enum class HubSection(val title: String, val route: String) {
    REPOS("Repositories", "user/repos"), ISSUES("Issues", "issues"), PULLS("Pull requests", "pulls"),
    RUNS("Actions", "actions/runs"), RELEASES("Releases", "releases"), BRANCHES("Branches", "branches")
}

data class HubItem(val title: String, val detail: String, val link: String)

/** All authenticated requests are pinned to GitHub's API origin, never to a project remote URL. */
class WorkspaceHub(context: Context) {
    private val vault = ApiKeyVault(context, "github")
    fun disconnect() = vault.clear()
    fun connected() = vault.read() != null
    fun connect(token: String): String {
        val user = JSONObject(request("user", token.trim())).getString("login")
        vault.save(token)
        return user
    }

    private fun request(path: String, token: String?, payload: JSONObject? = null): String {
        val connection = AstraOfflineNetwork.openHttp(URL("https://api.github.com/$path")) as HttpsURLConnection
        return try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 25_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2026-03-10")
            connection.setRequestProperty("User-Agent", "AstraCode-Android")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (payload != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type","application/json")
                connection.outputStream.use { it.write(payload.toString().toByteArray()) }
            }
            when (val code = connection.responseCode) {
                200 -> Unit
                401 -> error("GitHub token invalid or expired")
                403, 429 -> error("GitHub denied access or rate-limited this request")
                404 -> error("Repository or resource unavailable")
                else -> error("GitHub returned HTTP $code")
            }
            connection.inputStream.use { input ->
                val buffer = ByteArray(16_384)
                val out = ByteArrayOutputStream()
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(n + out.size() <= 4 * 1024 * 1024) { "GitHub response is too large" }
                    out.write(buffer, 0, n)
                }
                out.toString("UTF-8")
            }
        } finally { AstraOfflineNetwork.closeHttp(connection) }
    }

    private fun slug(repo: String) = requireNotNull(ProjectClone.githubUrl(repo)) { "Enter owner/repository" }
        .removePrefix("https://github.com/").removeSuffix(".git")

    fun dispatch(repo: String, workflow: String, ref: String): Long {
        require(workflow.matches(Regex("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,100}[.]ya?ml"))) { "Enter a workflow filename" }
        require(ref.matches(Regex("[a-zA-Z0-9_./-]{1,150}")) && ".." !in ref)
        val response = request("repos/" + slug(repo) + "/actions/workflows/$workflow/dispatches",
            requireNotNull(vault.read()) { "Connect a GitHub token with Actions write access" },JSONObject().put("ref",ref))
        return JSONObject(response).getLong("workflow_run_id")
    }
    fun runStatus(repo: String, id: Long): String {
        require(id > 0)
        val response = JSONObject(request("repos/" + slug(repo) + "/actions/runs/$id",vault.read()))
        return if (response.isNull("conclusion")) response.getString("status") else response.getString("conclusion")
    }
    fun catalogFile(repo: String): String {
        val item = JSONObject(request("repos/" + slug(repo) + "/contents/astracode.json",vault.read()))
        require(item.optString("type") == "file" && item.getInt("size") in 1..262144)
        return java.util.Base64.getMimeDecoder().decode(item.getString("content")).decodeToString(throwOnInvalidSequence = true)
    }

    fun installSkills(repo: String, selection: String, save: (SkillDocument) -> Boolean): String {
        val token = vault.read()
        return GitHubSkills.load(repo, selection, { request(it, token) }, save)
    }

    fun list(repo: String, section: HubSection, page: Int): List<HubItem> {
        require(page in 1..100)
        val token = vault.read()
        val route = if (section == HubSection.REPOS) {
            require(token != null) { "Connect GitHub to list your repositories" }
            section.route
        } else {
            require(repo.matches(Regex("[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9._-]{1,100}")) &&
                repo.substringAfter('/') !in setOf(".", "..")) { "Enter owner/repository" }
            "repos/$repo/${section.route}"
        }
        val raw = request("$route?per_page=20&page=$page", token)
        val items = if (section == HubSection.RUNS) JSONObject(raw).getJSONArray("workflow_runs") else JSONArray(raw)
        return buildList {
            for (i in 0 until items.length()) {
                val obj = items.getJSONObject(i)
                if (section == HubSection.ISSUES && obj.has("pull_request")) continue
                val title = when (section) {
                    HubSection.REPOS -> obj.getString("full_name")
                    HubSection.RUNS -> obj.optString("display_title", obj.optString("name"))
                    HubSection.ISSUES, HubSection.PULLS -> "#" + obj.getInt("number") + " " + obj.getString("title")
                    HubSection.BRANCHES -> obj.getString("name")
                    HubSection.RELEASES -> obj.optString("tag_name")
                }
                val detail = when (section) {
                    HubSection.REPOS -> if (obj.optBoolean("private")) "Private" else "Public"
                    HubSection.RUNS -> if (obj.isNull("conclusion")) obj.optString("status") else obj.getString("conclusion")
                    HubSection.BRANCHES -> obj.getJSONObject("commit").getString("sha").take(8)
                    HubSection.RELEASES -> obj.optString("published_at").take(10)
                    else -> obj.optString("state") + " · " + obj.optString("updated_at").take(10)
                }
                val url = if (section == HubSection.BRANCHES) "https://github.com/$repo/tree/" + android.net.Uri.encode(title, "/")
                    else obj.optString("html_url")
                if (url.startsWith("https://github.com/")) add(HubItem(title, detail, url))
            }
        }
    }
}
