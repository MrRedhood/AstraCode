package com.astracode.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.astracode.connectors.AiSecretRedactor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TERMUX = "com.termux"
private const val HOME = "/data/data/com.termux/files/home"
private const val BIN = "/data/data/com.termux/files/usr/bin/"
internal const val RUN_PERMISSION = "com.termux.permission.RUN_COMMAND"
private val callbacks = ConcurrentHashMap<String, CompletableDeferred<Bundle>>()

/** Only explicit, one-shot PendingIntents from our own requests reach this private receiver. */
class RuntimeResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        val callback = callbacks.remove(id) ?: return
        intent.getBundleExtra("result")?.let { callback.complete(it) }
            ?: callback.completeExceptionally(IllegalStateException("Termux returned no result"))
    }
}

internal enum class LocalAgent(val title: String, val command: String, val login: String) {
    ANTIGRAVITY("Antigravity", "agy", "agy login --no-browser"),
    CLAUDE("Claude Code", "claude", "claude auth login"),
    CODEX("Codex", "codex", "codex login --device-auth"),
    OPENCODE("OpenCode", "opencode", "opencode auth login"),
    DSH("DeepSeek Harness", "dsh", "dsh"),
}

internal enum class AccountAction { SIGN_IN, SWITCH, SIGN_OUT, STATUS }

internal data class PackageGroup(val label: String, val packages: String, val check: String)

internal object PhoneRuntime {
    val packages = listOf(
        PackageGroup("Build bridge", "python", "python --version"),
        PackageGroup("JDK 17", "openjdk-17", "javac -version"),
        PackageGroup("JDK 21", "openjdk-21", "javac -version"),
        PackageGroup("Gradle", "gradle", "gradle --version"),
        PackageGroup("Kotlin", "kotlin", "kotlinc -version"),
        PackageGroup("C / C++", "clang cmake ninja make", "clang++ --version"),
        // Termux’s rolling repository can publish AAPT2 against a newer C++
        // ABI than the bundled bootstrap. Explicitly request its runtime in the
        // same authenticated APT transaction, not a global package upgrade.
        PackageGroup("Android tools", "aapt2 apksigner libc++", "aapt2 version"),
        PackageGroup("Android SDK", "android-sdk", "test -d \"\$PREFIX/opt/android-sdk/platforms\""),
        PackageGroup("Flutter", "flutter", "flutter --version"),
        PackageGroup("Node.js", "nodejs-lts", "npm --version"),
        PackageGroup("Git & SSH", "git openssh", "git --version"),
        PackageGroup("Linux", "proot-distro", "proot-distro --version"),
        PackageGroup("Termux User Repository", "tur-repo", "pkg update -y"),
        PackageGroup("VS Code host", "code-server", "code-server --version"),
        PackageGroup("Go", "golang", "go version"),
        PackageGroup("Rust", "rust", "rustc --version"),
    )

    fun installed(context: Context) = context.packageManager.getLaunchIntentForPackage(TERMUX) != null
    // The legacy companion is never selected by an OS permission inherited from an older release.
    fun enableCompanion(context: Context, value: Boolean) {
        context.getSharedPreferences("runtime", Context.MODE_PRIVATE).edit().putBoolean("external", value).apply()
    }
    fun granted(context: Context) =
        context.getSharedPreferences("runtime", Context.MODE_PRIVATE).getBoolean("external", false) &&
            context.checkSelfPermission(RUN_PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun intent(program: String, arguments: Array<String>, background: Boolean) =
        Intent("com.termux.RUN_COMMAND").apply {
            setClassName(TERMUX, "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", BIN + program)
            putExtra("com.termux.RUN_COMMAND_WORKDIR", HOME)
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arguments)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
            if (!background) putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        }

    private fun launch(context: Context, request: Intent) {
        check(installed(context)) { "This toolchain is unavailable in the bundled runtime" }
        check(granted(context)) { "Allow Termux commands in Tools first" }
        checkNotNull(context.startForegroundService(request)) { "Termux did not start" }
    }

    private const val PATH = "export PATH=\"\$HOME/.local/bin:\$HOME/.antigravity/bin:\$HOME/.opencode/bin:\$PATH\"\n"

    fun validTarget(value: String): Boolean =
        value.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,62}@[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}:[0-9]{1,5}")) &&
            value.substringAfterLast(':').toIntOrNull() in 1..65535

    fun ssh(context: Context, target: String, transfer: Boolean) {
        com.astracode.connectors.AstraOfflineNetwork.requireOnline()
        require(validTarget(target))
        val args = arrayOf(if (transfer) "-P" else "-p", target.substringAfterLast(':'),
            "-o", "StrictHostKeyChecking=ask", target.substringBeforeLast(':'))
        launch(context, intent(if (transfer) "sftp" else "ssh", args, false))
        openTerminal(context)
    }

    fun openTerminal(context: Context) {
        check(granted(context)) { "External runtime disabled" }
        val activity = context.packageManager.getLaunchIntentForPackage(TERMUX) ?: error("Install Termux first")
        context.startActivity(activity)
    }

    /** Credentials and interactive login stay in the vendor CLI. No transcript callback. */
    fun account(context: Context, agent: LocalAgent, action: AccountAction, linux: Boolean) {
        com.astracode.connectors.AstraOfflineNetwork.requireOnline()
        val cmd = when (action) {
            AccountAction.SIGN_IN -> agent.login
            AccountAction.SWITCH -> "agy logout && agy login --no-browser"
            AccountAction.SIGN_OUT -> "agy logout"
            AccountAction.STATUS -> "agy login --status && echo 'Signed in' || echo 'Check your sign-in'"
        }
        require(agent == LocalAgent.ANTIGRAVITY || action == AccountAction.SIGN_IN)
        val script = PATH + cmd + "\necho 'Press Enter to close'; read -r"
        val args = if (linux) arrayOf("login", "debian", "--", "bash", "-lc", script) else arrayOf("-lc", script)
        launch(context, intent(if (linux) "proot-distro" else "bash", args, false))
        openTerminal(context)
    }

    fun setup(context: Context, step: AgentSetup) {
        com.astracode.connectors.AstraOfflineNetwork.requireOnline()
        val task = when (step) {
            AgentSetup.DEBIAN -> "proot-distro install debian"
            AgentSetup.AGY -> """
                set -eu
                apt-get update
                apt-get install -y ca-certificates curl less
                installer=${'$'}(mktemp)
                trap 'rm -f -- "${'$'}installer"' EXIT
                curl --proto '=https' --proto-redir '=https' -fsSL https://antigravity.google/cli/install.sh -o "${'$'}installer"
                LESSSECURE=1 less -- "${'$'}installer"
                printf 'Type INSTALL to run the Google Antigravity installer or press Enter to cancel. '
                read -r answer
                [ "${'$'}answer" = INSTALL ] || exit 0
                bash "${'$'}installer"
            """.trimIndent()
        }
        val script = "(\n" + task + "\n)\necho 'Press Enter to close'; read -r"
        if (step == AgentSetup.DEBIAN) {
            launch(context, intent("bash", arrayOf("-lc", script), false))
        } else {
            launch(context, intent("proot-distro", arrayOf("login", "debian", "--", "bash", "-lc", script), false))
        }
        openTerminal(context)
    }

    suspend fun antigravityInfo(context: Context, linux: Boolean, usage: Boolean): String {
        val cmd = if (usage) "agy usage" else "agy models"
        val result = com.astracode.connectors.AstraOfflineNetwork.beginExternal().use { background(context, arrayOf("-lc", PATH + "NO_COLOR=1 " + cmd), "", 45_000L, linux) }
        return result.replace(Regex("\u001B\\[[0-9;]*[A-Za-z]"), "").trim()
    }

    suspend fun readEditorCopy(context: Context, project: String, path: String): String {
        val code = context.assets.open("editor_read.py").bufferedReader().use { it.readText() }
        val input = org.json.JSONArray().put(project).put(path).toString()
        val raw = background(context, arrayOf("-lc", "exec python -I -c \"\$1\"", "astracode", code), input, 30_000L)
        return EditorCopyIndex.decode(raw)
    }

    fun desktopSession(context: Context, setup:Boolean) {
        if(setup)com.astracode.connectors.AstraOfflineNetwork.requireOnline()
        val task=if(setup)DESKTOP_SETUP_COMMAND else desktopStartScript
        val script="(\n"+task+"\n)\necho 'Press Enter to close'; read -r"
        launch(context,intent("proot-distro",arrayOf("login","debian","--","bash","-lc",script),false))
        openTerminal(context)
    }

    suspend fun desktopControl(context:Context,stop:Boolean):String = background(context,arrayOf("-lc",if(stop)desktopStopScript else desktopStatusScript),"",25_000L,linux=true)

    fun startEditor(context: Context, project: String) {
        require(project.matches(Regex("project-[a-z0-9_]{6,64}")))
        val arguments = arrayOf("--bind-addr", "127.0.0.1:8080", "--auth", "password",
            "--disable-telemetry", "--open", "$HOME/AstraCode/$project")
        launch(context, intent("code-server", arguments, false))
        openTerminal(context)
    }

    private val extensionName = Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,89}[.][a-zA-Z0-9][a-zA-Z0-9_-]{0,89}")

    fun parseExtensions(output: String): List<Pair<String, String>> = output.lineSequence().mapNotNull { line ->
        val id = line.substringBefore('@').trim()
        val version = line.substringAfter('@', "").trim()
        if (id.matches(extensionName) && version.matches(Regex("[0-9][a-zA-Z0-9.+_-]{0,80}"))) id to version else null
    }.distinctBy { it.first }.sortedBy { it.first.lowercase() }.take(250).toList()

    suspend fun installedExtensions(context: Context) = parseExtensions(
        background(context, arrayOf("-lc", "code-server --list-extensions --show-versions"), "", 60_000L),
    )

    suspend fun changeExtension(context: Context, id: String, remove: Boolean): String {
        require(id.matches(extensionName)) { "Enter a publisher.extension ID" }
        val action = if (remove) "--uninstall-extension" else "--install-extension"
        return if(remove) background(context, arrayOf("-lc", "code-server $action \"\$1\"", "astracode", id), "", 300_000L)
        else com.astracode.connectors.AstraOfflineNetwork.beginExternal().use { background(context, arrayOf("-lc", "code-server $action \"\$1\"", "astracode", id), "", 300_000L) }
    }

    fun startBuild(context: Context, port: Int, profile: String, ticket: String) {
        com.astracode.connectors.AstraOfflineNetwork.requireOnline()
        val code = context.assets.open("local_build.py").bufferedReader().use { it.readText() }
        launch(context, intent("python", arrayOf("-I", "-c", code, port.toString(), profile), true)
            .putExtra("com.termux.RUN_COMMAND_STDIN", ticket + "\n"))
    }

    suspend fun installedPackages(context: Context): Set<String> {
        val names = packages.flatMap { it.packages.split(' ') }.distinct()
        require(names.all { it.matches(Regex("[a-z0-9+-]+")) })
        val script = "set -e\ncommand -v dpkg-query >/dev/null\n" +
            "for name in \"\$@\"; do if [ \"\$(dpkg-query -W -f='\${Status}' \"\$name\" 2>/dev/null)\" = 'install ok installed' ]; then echo \"\$name\"; fi; done"
        return background(context, arrayOf("-lc", script, "astracode") + names.toTypedArray(), "", 45_000L)
            .lineSequence().filter { it in names }.toSet()
    }

    suspend fun install(context: Context, group: PackageGroup): String {
        require(group in packages)
        val script = "set -eo pipefail\n" +
            "pkg install -y " + group.packages + " 2>&1 | tail -c 4096\n" +
            group.check + " 2>&1 | tail -c 1024"
        return com.astracode.connectors.AstraOfflineNetwork.beginExternal().use { background(context, arrayOf("-lc", script), "", 20 * 60_000L) }
    }

    suspend fun ask(context: Context, agent: LocalAgent, linux: Boolean, model: String, request: String): String {
        require(model.isEmpty() || model.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_./:+ -]{0,127}"))) { "Invalid CLI model ID" }
        require(request.toByteArray().size <= 96 * 1024) { "Shorten this request or start a new chat" }
        // User input goes through stdin and quoted positional arguments, never through shell source.
        val agentCommand = when (agent) {
            LocalAgent.ANTIGRAVITY -> "agy --mode plan --disable-slash-commands \"\$@\" -p \"\$prompt\""
            LocalAgent.CLAUDE -> "claude --tools '' \"\$@\" -p \"\$prompt\""
            LocalAgent.CODEX -> "codex exec --skip-git-repo-check --sandbox read-only \"\$@\" - < <(printf '%s' \"\$prompt\")"
            LocalAgent.DSH -> {
                require(model.isBlank()) { "Choose the model in DeepSeek Harness setup" }
                "dsh --profile headless - < <(printf '%s' \"\$prompt\")"
            }
            LocalAgent.OPENCODE -> "opencode run --agent plan \"\$@\" -- \"\$prompt\""
        }
        val script = PATH + "set -e\nwork=\$(mktemp -d)\ntrap 'rm -rf -- \"\$work\"' EXIT\n" +
            "cd \"\$work\"\nprompt=\$(cat)\ntimeout 240 " + agentCommand
        val args = arrayOf("-lc", script, "astracode") +
            (if (model.isEmpty()) emptyArray<String>() else arrayOf("--model", model))
        val output = com.astracode.connectors.AstraOfflineNetwork.beginExternal().use { background(context, args, request, 260_000L, linux) }
        return output.trim().ifBlank { error("No reply from ${agent.title}") }
    }

    private suspend fun background(
        context: Context, args: Array<String>, stdin: String, timeout: Long, linux: Boolean = false,
    ): String {
        val id = UUID.randomUUID().toString()
        val callback = Intent(context, RuntimeResultReceiver::class.java)
            .setData(Uri.parse("astracode://runtime/$id"))
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(context, 0, callback, mutable or PendingIntent.FLAG_ONE_SHOT)
        val result = CompletableDeferred<Bundle>()
        callbacks[id] = result
        try {
            val arguments = if (linux) arrayOf("login", "debian", "--", "bash") + args else args
            launch(context, intent(if (linux) "proot-distro" else "bash", arguments, true)
                .putExtra("com.termux.RUN_COMMAND_STDIN", stdin)
                .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pending))
            val data = withTimeoutOrNull(timeout) { result.await() }
                ?: error("Termux timed out. Check allow-external-apps and the running session.")
            val output = data.getString("stdout").orEmpty()
            if (data.getInt("exitCode", -1) != 0 || data.getInt("err", android.app.Activity.RESULT_OK) != android.app.Activity.RESULT_OK) {
                val detail = listOf("errmsg", "stderr", "stdout").firstNotNullOfOrNull {
                    data.getString(it)?.trim()?.takeIf(String::isNotBlank)
                }
                error(AiSecretRedactor.redact(detail?.takeLast(700) ?: "Termux command failed").content)
            }
            require((data.getString("stdout_original_length")?.toIntOrNull() ?: output.length) <= output.length) {
                "Termux truncated the reply. Request a shorter answer."
            }
            return AiSecretRedactor.redact(output.take(60_000)).content
        } finally {
            callbacks.remove(id)
            pending.cancel()
        }
    }
}
