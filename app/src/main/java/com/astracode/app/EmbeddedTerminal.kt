package com.astracode.app

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.io.File

/** TerminalView and the PTY are Termux components, independent of the external service. */
internal class EmbeddedTerminal(context: Context, root: File) :
    TerminalSessionClient, TerminalViewClient {
    private val workspace = root.canonicalFile
    private val home = File(context.filesDir, "terminal/home")
    private val temp = File(context.cacheDir, "terminal")
    private val rc = File(home, ".astracoderc")
    private var fontPixels = 0
    private var view: TerminalView? = null
    var session by mutableStateOf<TerminalSession?>(null)
        private set
    var ended by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set

    fun start(directory: String) {
        if (session?.isRunning == true) return
        failure = null
        try {
            check((home.isDirectory || home.mkdirs()) && (temp.isDirectory || temp.mkdirs()))
            val cwd = File(directory).canonicalFile
            require(cwd.isDirectory && (cwd == workspace || cwd.path.startsWith(workspace.path + "/")))
            if (!rc.exists()) rc.writeText("""
                export PS1='AstraCode ${'$'} '
                alias ll='ls -lah'
                alias cls='clear'
                alias project='cd "${'$'}PROJECT"'
                echo 'AstraCode • Termux terminal • Android shell'
                echo 'Use toybox to list tools. Type project to return to this workspace.'
            """.trimIndent() + "\n")
            val env = listOf("HOME=$home","PROJECT=$workspace","ENV=$rc","TERM=xterm-256color","TMPDIR=$temp",
                "PATH=/system/bin:/system/xbin","SHELL=/system/bin/sh","LANG=en_US.UTF-8",
                "ANDROID_ROOT=/system","ANDROID_DATA=/data")
            ended = false
            val next = TerminalSession("/system/bin/sh",cwd.path,arrayOf("sh","-i"),env.toTypedArray(),3000,this)
            next.updateSize(80,24,9,18)
            session = next
        } catch (e: Exception) { failure = e.message ?: "Could not prepare terminal" }
    }

    fun attach(target: TerminalView, active: TerminalSession) {
        view = target
        target.setTerminalViewClient(this)
        if (fontPixels == 0) fontPixels = (14 * target.resources.displayMetrics.density).toInt()
        target.setTextSize(fontPixels)
        target.attachSession(active)
        target.isFocusableInTouchMode = true
        target.requestFocus()
    }
    fun detach() { view = null }
    fun close() {
        detach()
        session?.takeIf { it.pid > 0 }?.finishIfRunning()
        session = null
    }
    override fun onTextChanged(changed: TerminalSession) {
        if (changed === session) view?.onScreenUpdated()
    }
    override fun onSessionFinished(finished: TerminalSession) {
        if (finished === session) ended = true
    }
    override fun onColorsChanged(session: TerminalSession) = onTextChanged(session)
    override fun onSingleTapUp(event: MotionEvent) {
        val target = view ?: return
        target.requestFocus()
        target.context.getSystemService(InputMethodManager::class.java)?.showSoftInput(target,0)
    }
    override fun onScale(scale: Float): Float {
        val target = view ?: return 1f
        if (scale in 0.92f..1.08f) return scale
        val density = target.resources.displayMetrics.density
        fontPixels = (fontPixels * scale).toInt().coerceIn((9*density).toInt(), (26*density).toInt())
        target.setTextSize(fontPixels)
        return 1f
    }
    // Terminal control sequences cannot read or overwrite the system clipboard.
    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {}
    override fun onPasteTextFromClipboard(session: TerminalSession) {}
    override fun onBell(session: TerminalSession) {}
    override fun onTerminalCursorStateChange(state: Boolean) {}
    override fun onTitleChanged(session: TerminalSession) {}
    override fun getTerminalCursorStyle(): Int? = null
    override fun shouldBackButtonBeMappedToEscape() = false
    override fun shouldEnforceCharBasedInput() = true
    override fun shouldUseCtrlSpaceWorkaround() = false
    override fun isTerminalViewSelected() = view != null
    override fun copyModeChanged(copyMode: Boolean) {}
    override fun onKeyDown(keyCode: Int, event: KeyEvent, session: TerminalSession) = false
    override fun onKeyUp(keyCode: Int, event: KeyEvent) = false
    override fun onLongPress(event: MotionEvent) = false
    override fun readControlKey() = false
    override fun readAltKey() = false
    override fun readShiftKey() = false
    override fun readFnKey() = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession) = false
    override fun onEmulatorSet() {}
    override fun logError(tag: String?, message: String?) {}
    override fun logWarn(tag: String?, message: String?) {}
    override fun logInfo(tag: String?, message: String?) {}
    override fun logDebug(tag: String?, message: String?) {}
    override fun logVerbose(tag: String?, message: String?) {}
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
    override fun logStackTrace(tag: String?, e: Exception?) {}
}

@Composable
internal fun TerminalPane(terminal: EmbeddedTerminal, directory: String, modifier: Modifier = Modifier) {
    val active = terminal.session
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(modifier.padding(6.dp)) {
        if (active == null) {
            Note("Start an interactive Android shell using the built-in Termux terminal. The private home and settings stay in AstraCode. Standard Termux pkg packages require the optional companion.")
            terminal.failure?.let { Text(it) }
            Button({ terminal.start(directory) },Modifier.testTag("start-pty")) { Text("Start shell") }
        } else {
            key(active) {
                AndroidView(factory = { ctx -> TerminalView(ctx, null).also { terminal.attach(it,active) } },
                    modifier = Modifier.fillMaxWidth().weight(1f).background(Color.Black).testTag("embedded-terminal"))
                DisposableEffect(active) { onDispose { terminal.detach() } }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                if (terminal.ended) TextButton({ terminal.start(directory) }) { Text("Restart") }
                else {
                    listOf("Ctrl+C" to "\u0003","Tab" to "\t","Esc" to "\u001b","↑" to "\u001b[A",
                        "↓" to "\u001b[B","←" to "\u001b[D","→" to "\u001b[C","Enter" to "\r").forEach { (name, keys) ->
                        TextButton({ active.write(keys) }) { Text(name) }
                    }
                    TextButton({ clipboard.getText()?.text?.take(8192)?.let { active.emulator?.paste(it) } }) { Text("Paste") }
                }
                TextButton({ terminal.close() }) { Text("End session") }
            }
        }
    }
}
