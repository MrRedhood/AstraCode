package com.astracode.connectors

import java.nio.file.Files
import java.util.Base64
import kotlin.test.*
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.transport.RefSpec
import org.json.JSONObject
import org.json.JSONArray

class GitHubTransferTest {
    @Test fun sshTransferVerifiesBranchAndFetchLeavesDirtyWorktreeAlone() {
        val parent = Files.createTempDirectory("transfer").toFile()
        try {
            val remote = parent.resolve("source").apply { mkdir() }
            val project = parent.resolve("clone").apply { mkdir() }
            val isolated = parent.resolve("isolated").apply { mkdir() }
            val git = WorkspaceGit(remote)
            git.initialize()
            fun publish(value: String) {
                remote.resolve("example.kt").writeText(value)
                git.stage("example.kt")
                git.commit(git.summary(), "Astra", "test@example.com", value)
            }
            fun transfer(to: java.io.File) {
                ProjectClone.github("owner/repo", to, ssh = { url ->
                    assertEquals("git@github.com:owner/repo.git", url)
                    Git.open(to).use {
                        it.fetch().setRemote(remote.toURI().toString())
                            .setRefSpecs(RefSpec("+refs/heads/*:refs/remotes/origin/*")).call()
                    }
                    "ref: refs/heads/" + git.summary().branch + "\tHEAD\n" + git.summary().head + "\tHEAD\n"
                })
            }
            assertFails { ProjectClone.github("https://github.com.evil/owner/repo", project, "fake") }
            assertFails { ProjectClone.github("owner/repo;pwd", project, ssh = { error("unexpected") }) }
            publish("first")
            transfer(project)
            assertEquals("first", project.resolve("example.kt").readText())
            project.resolve("example.kt").writeText("draft")
            publish("second")
            transfer(isolated)
            ProjectClone.updateTracking(project, isolated)
            assertEquals("draft", project.resolve("example.kt").readText())
            Git.open(project).use {
                assertEquals(git.summary().head, it.repository.resolve("refs/remotes/origin/" + git.summary().branch).name)
            }
        } finally { parent.deleteRecursively() }
    }

    @Test fun installSpecificOrAllOnlyFromPinnedBlobPaths() {
        val id = "a".repeat(40)
        val content = "Test the selected path.".toByteArray()
        val tree = JSONArray()
        listOf("skills/check/SKILL.md", "lint/SKILL.md", "setup.sh").forEach {
            tree.put(JSONObject().put("path", it).put("mode","100644").put("sha",id).put("size",content.size))
        }
        fun get(path: String) = when(path) {
            "repos/team/tools/git/trees/HEAD?recursive=1" -> JSONObject().put("tree", tree).toString()
            "repos/team/tools/git/blobs/$id" -> JSONObject().put("sha",id).put("encoding","base64")
                .put("content",Base64.getEncoder().encodeToString(content)).toString()
            else -> error(path)
        }
        val saved = mutableSetOf<String>()
        fun load(selector: String) = GitHubSkills.load("https://github.com/team/tools",selector,::get) {
            assertContentEquals(content, it.content)
            saved.add(it.path)
        }
        assertContains(load("check"), "Installed 1")
        assertEquals(setOf("skills/check/SKILL.md"), saved)
        assertContains(load("all"), "Already installed 1")
        assertEquals(2, saved.size)
        assertFails { load("unknown") }
        assertFails { GitHubSkills.load("https://notgithub.com/team/tools","all",::get) { true } }
        assertEquals(50, developmentSkills.size)
        assertTrue(developmentSkills.all { it.skill!!.length > 100 })
    }
}
