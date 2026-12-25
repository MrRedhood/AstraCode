package com.astracode.app

import android.content.Context
import com.astracode.connectors.ApiKeyVault
import com.astracode.connectors.ProjectClone
import com.astracode.connectors.ProjectCloneProgress
import java.io.File
import java.nio.file.Files

internal enum class GitAuth(val label: String) { PUBLIC("Public"), PAT("Saved PAT"), SSH("SSH key") }
internal data class CloneSource(val url: String, val auth: GitAuth)

internal fun CloneSource.cloneInto(context: Context, directory: File,control:CloneRunControl?=null,
    cancellation:()->Boolean={false}) {
    val progress:(ProjectCloneProgress)->Unit = { control?.report(it) }
    val cancelled:()->Boolean = { control?.isCancelled()==true || cancellation() }
    when (auth) {
        GitAuth.PUBLIC -> ProjectClone.github(url, directory,progress=progress,cancelled=cancelled)
        GitAuth.PAT -> {
            val token=requireNotNull(ApiKeyVault(context, "github").read()?.takeIf { it.isNotBlank() }) {
                "Connect a token in GitHub first"
            }
            try { ProjectClone.github(url, directory, token,progress=progress,cancelled=cancelled) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (interrupted: InterruptedException) { throw interrupted }
            catch (failure: Exception) {
                // Never display or persist the exact saved credential, even if
                // an HTTP/network exception unexpectedly echoes it.
                throw java.io.IOException(cleaned(failure.message.orEmpty().replace(token,"[redacted]"))
                    .take(500).ifBlank { "GitHub clone failed. Check the saved token and repository access." })
            }
        }
        GitAuth.SSH -> ProjectClone.github(url, directory, ssh = { remote ->
            val shell = TermuxShell.get(context)
            val runner = shell.runner(directory)
            // https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/githubs-ssh-key-fingerprints
            val hosts = File.createTempFile("github", ".hosts", shell.tmp)
            try {
                hosts.writeText("github.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl\n")
                val script = """
                    export GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null GIT_TERMINAL_PROMPT=0
                    export GIT_SSH_COMMAND="ssh -F /dev/null -i ${shell.home}/.ssh/id_ed25519 -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=15 -o StrictHostKeyChecking=yes -o GlobalKnownHostsFile=/dev/null -o UserKnownHostsFile=$hosts -o HostKeyAlgorithms=ssh-ed25519"
                    git ls-remote --symref '$remote' HEAD &&
                    git fetch --quiet --no-tags '$remote' '+refs/heads/*:refs/remotes/origin/*'
                """.trimIndent()
                val result = runner.execute(script, timeoutMillis = 180_000L)
                check(!result.timedOut && result.exitCode == 0) {
                    "SSH fetch failed. Check git, openssh, the registered id_ed25519 key, connection and repository access."
                }
                result.standardOutput
            } finally { hosts.delete() }
        },progress=progress,cancelled=cancelled)
    }
}

internal fun fetchGitHub(context: Context, project: File, auth: GitAuth, expectedOrigin:String,
    cancelled:()->Boolean={false}): String {
    fun checkCancelled() {
        if(cancelled()||Thread.currentThread().isInterrupted)throw InterruptedException("Git fetch cancelled")
    }
    checkCancelled()
    val currentOrigin = ProjectClone.origin(project)
    require(currentOrigin == expectedOrigin) { "GitHub origin changed. Review it before fetching again." }
    val source = CloneSource(currentOrigin, auth)
    val temp = Files.createTempDirectory(context.cacheDir.toPath(), "fetch-").toFile()
    try {
        source.cloneInto(context, temp,cancellation=cancelled)
        // Do not start modifying tracking refs after cancellation of an
        // isolated fetch. Once a ref update begins it cannot promise rollback.
        checkCancelled()
        ProjectClone.updateTracking(project, temp,cancelled)
        return "Fetched " + source.url + " · Remote branches updated. Your files are unchanged."
    } finally {
        // The isolated fetch directory is ours. Never follow links when removing it.
        runCatching {
            Files.walk(temp.toPath()).use { paths ->
                paths.sorted(java.util.Comparator.reverseOrder<java.nio.file.Path>())
                    .forEach { Files.deleteIfExists(it) }
            }
        }
    }
}
