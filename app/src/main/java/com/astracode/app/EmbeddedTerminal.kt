package com.astracode.app

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import com.astracode.ui.theme.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.astracode.terminal.TerminalCommandRunner
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import java.io.File

/** TerminalView and the PTY are Termux components, independent of the external service. */
internal class EmbeddedTerminal(context: Context, root: File,private val additionalShell:Boolean=false) :
    TerminalSessionClient, TerminalViewClient {
    private val workspace = root.canonicalFile
    private val app = context.applicationContext
    internal val proStore = TerminalProStore(app,workspace)
    internal fun projectDirectory()=workspace
    /** Create a fresh one-shot runner so each reviewed direct Quick Run sees the latest project profile. */
    internal fun projectCommandRunner():TerminalCommandRunner{
        val runtime=TermuxShell.get(app)
        return TerminalCommandRunner(workspace,shellOverride=runtime.bash,maximumTimeoutMillis=900_000L,
            shellEnvironment=mergeTerminalProjectEnvironment(runtime.environment(workspace),proStore.environment()))
    }
    private var restoredDirectory: String? = null
    private var lastStartRelative: String? = null
    internal fun restoreStartDirectory(relative:String){ lastStartRelative=null;restoredDirectory=runCatching{proStore.directory(relative).relativeTo(workspace).invariantSeparatorsPath}.getOrNull() }
    internal fun reviewedDirectory():Pair<String,Boolean>{
        val active=session
        if(active!=null && active.isRunning && active.pid>0){
            val observed=runCatching {
                val cwd=File("/proc/"+active.pid+"/cwd").canonicalFile
                require(cwd.isDirectory&&(cwd==workspace||cwd.path.startsWith(workspace.path+File.separator)))
                val relative=cwd.relativeTo(workspace).invariantSeparatorsPath
                proStore.directory(relative);relative
            }.getOrNull()
            if(observed!=null)return observed to true
        }
        val fallback=lastStartRelative?:restoredDirectory.orEmpty()
        return (if(runCatching{proStore.directory(fallback)}.isSuccess)fallback else "") to false
    }
    private val workspaceGroup = lazy { TerminalWorkspaceSessions(this) }
    val workspaceSessions get() = workspaceGroup.value
    fun newSibling() = EmbeddedTerminal(app, workspace,true)
    fun closeWorkspace() { if (workspaceGroup.isInitialized()) workspaceGroup.value.closeAll() else close() }
    fun completionNames(directory:String) = terminalCompletionNames(workspace,directory)
    private var fontPixels = 0
    private var preferencePixels = 0
    private var view: TerminalView? = null
    var session by mutableStateOf<TerminalSession?>(null)
        private set
    var ended by mutableStateOf(false)
        private set
    var activeProfile by mutableStateOf<TerminalShellProfile?>(null)
        private set
    // UI receipt for delivered PTY output only, independent of key/touch activity.
    var outputStamp by mutableLongStateOf(0L)
        private set
    var failure by mutableStateOf<String?>(null)
        private set

    var captureRunId:String?=null
        private set
    /** Main-thread explicit review of already-rendered terminal text. No input listener or PTY tap. */
    fun captureReviewedScreen(label:String):PtyScreenCapture{
        check(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())
        val actual=requireNotNull(session){"Start a shell first"}
        val runId=requireNotNull(captureRunId){"No actual shell session"}
        val emu=requireNotNull(actual.emulator){"Screen is not initialized"}
        require(emu.mRows in 1..120&&emu.mColumns in 1..400){"Resize the terminal to capture a bounded screen"}
        val buffer=emu.screen
        val scrollback=minOf(buffer.activeTranscriptRows,120-emu.mRows)
        val raw=buffer.getSelectedText(0,-scrollback,emu.mColumns-1,emu.mRows-1,true)
        check(session===actual&&captureRunId==runId){"PTY changed during review"}
        return PtyScreenCapture(runId,label,System.currentTimeMillis(),reviewedPtyLines(raw))
    }
    fun start(directory: String, scrollback: Int = 3_000) {
        if (session?.isRunning == true) return
        failure = null
        try {
            if(additionalShell){val info=android.app.ActivityManager.MemoryInfo();requireNotNull(app.getSystemService(android.app.ActivityManager::class.java)).getMemoryInfo(info);check(!info.lowMemory&&info.availMem>=64L*1024*1024){"Not enough memory for another terminal session. Close other shells."}}
            val runtime = TermuxShell.get(app)
            val cwd = restoredDirectory?.let{runCatching{proStore.directory(it)}.getOrNull()}?:File(directory).canonicalFile
            require(cwd.isDirectory && (cwd == workspace || cwd.path.startsWith(workspace.path + "/")))
            val profile=proStore.profile()
            val launch=requireNotNull(runtime.interactiveLaunch(profile)){
                "Selected ${profile.title} shell is unavailable. Install ${profile.tool} in compatible Toolchains or choose Bash in Terminal Pro."
            }
            val env=(mergeTerminalProjectEnvironment(runtime.environment(workspace),proStore.environment())+
                mapOf("SHELL" to launch.selected.file.absolutePath)).map{(key,value)->"$key=$value"}
            ended=false
            outputStamp=0L
            val next=TerminalSession(launch.program.absolutePath,cwd.path,launch.arguments.toTypedArray(),env.toTypedArray(),scrollback.coerceIn(1_000,5_000),this)
            next.updateSize(80,24,9,18)
            session=next
            activeProfile=profile
            lastStartRelative=cwd.relativeTo(workspace).invariantSeparatorsPath
            restoredDirectory=null
            captureRunId=java.util.UUID.randomUUID().toString()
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
    fun applyTextPreference(target: TerminalView, pixels: Int) {
        if (preferencePixels == pixels) return
        preferencePixels = pixels
        fontPixels = pixels
        target.setTextSize(fontPixels)
    }
    fun detach(target:TerminalView?=null) { if(target==null || view===target)view = null }
    fun close() {
        detach()
        session?.takeIf { it.pid > 0 }?.finishIfRunning()
        session = null
        activeProfile = null
        outputStamp = 0L
        captureRunId=null
    }
    override fun onTextChanged(changed: TerminalSession) {
        if (changed === session){
            val now=android.os.SystemClock.elapsedRealtime()
            if(outputStamp==0L||now-outputStamp>=250L)outputStamp=now
            view?.onScreenUpdated()
        }
    }
    override fun onSessionFinished(finished: TerminalSession) {
        if (finished === session) ended = true
    }
    override fun onColorsChanged(session: TerminalSession) { if(session===this.session)view?.onScreenUpdated() }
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
    override fun onKeyDown(keyCode: Int, event: KeyEvent, session: TerminalSession):Boolean{return false}
    override fun onKeyUp(keyCode: Int, event: KeyEvent) = false
    override fun onLongPress(event: MotionEvent) = false
    override fun readControlKey() = false
    override fun readAltKey() = false
    override fun readShiftKey() = false
    override fun readFnKey() = false
    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession):Boolean{return false}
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
internal fun TerminalPane(terminal: EmbeddedTerminal, directory: String, modifier: Modifier = Modifier,
    options: AstraWorkspaceOptions = AstraWorkspaceOptions(), compact: Boolean = false) {
    val textPixels = with(LocalDensity.current) { options.terminalFont.sp.roundToPx() }
    val active = terminal.session
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val scheme = MaterialTheme.colorScheme
    Column(modifier.padding(if(compact)4.dp else 8.dp),verticalArrangement=Arrangement.spacedBy(if(compact)3.dp else 8.dp)) {
        // The persistent PTY reports shell lifetime, not individual command execution.
        val state=when { active==null -> "Not started"; terminal.ended -> "Exited"; active.isRunning -> if(compact)"Open" else "Shell open"; else -> "Starting" }
        val running=active?.isRunning==true&&!terminal.ended
        Column(Modifier.fillMaxWidth().glass(radius=16).padding(horizontal=10.dp,vertical=if(compact)4.dp else 8.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Surface(shape=MaterialTheme.shapes.small,color=scheme.secondaryContainer,modifier=Modifier.size(if(compact)28.dp else 34.dp)) {
                    Box(contentAlignment=Alignment.Center) {
                        Icon(Icons.Outlined.Terminal,null,Modifier.size(18.dp),tint=scheme.onSecondaryContainer)
                    }
                }
                Column(Modifier.weight(1f)) {
                    if(!compact) Text("Local terminal",style=MaterialTheme.typography.titleMedium)
                    terminal.activeProfile?.let{profile->
                        Text(profile.title,style=MaterialTheme.typography.labelMedium,color=scheme.secondary,
                            modifier=Modifier.testTag("active-terminal-shell-profile"))
                    }
                    if(compact) Text(File(directory).name.ifBlank { "Workspace" },style=MaterialTheme.typography.labelSmall,
                        maxLines=1,overflow=TextOverflow.Ellipsis,color=scheme.onSurfaceVariant)
                }
                Surface(shape=MaterialTheme.shapes.small,color=if(running)scheme.secondaryContainer else scheme.surfaceContainerHighest) {
                    Text(state,Modifier.padding(horizontal=8.dp,vertical=4.dp).testTag("terminal-shell-state"),style=MaterialTheme.typography.labelMedium,
                        color=if(running)scheme.onSecondaryContainer else scheme.onSurfaceVariant)
                }
            }
            if(!compact) Text(directory.ifBlank { "Workspace" },style=MaterialTheme.typography.labelSmall,
                color=scheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        terminal.failure?.let{message->
            Text(message,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error,
                modifier=Modifier.fillMaxWidth().glass(radius=12).padding(8.dp).testTag("terminal-start-error"))
        }
        PtyOutputPulse(terminal)
        if (active == null) {
            Note("A local shell runs inside AstraCode. Open Terminal Pro to select an installed shell.")
            Button({ terminal.start(directory, options.terminalScrollback) },Modifier.fillMaxWidth().testTag("start-pty")) { Text("Start shell") }
        } else {
            key(active) {
                AndroidView(factory = { ctx -> TerminalView(ctx, null).also { terminal.attach(it,active) } },
                    modifier = Modifier.fillMaxWidth().weight(1f).glass(radius=16).padding(2.dp).background(Color.Black).testTag("embedded-terminal"),
                    onRelease = { terminal.detach(it) },
                    update = { terminal.applyTextPreference(it, textPixels) })
            }
            Row(Modifier.fillMaxWidth().glass(radius=16).padding(horizontal=4.dp).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
                if (terminal.ended) TextButton({ terminal.start(directory,options.terminalScrollback) }) { Text("Restart") }
                else if (options.terminalQuickKeys) {
                    listOf("Ctrl+C" to "\u0003","Tab" to "\t","Esc" to "\u001b","↑" to "\u001b[A",
                        "↓" to "\u001b[B","←" to "\u001b[D","→" to "\u001b[C","Enter" to "\r").forEach { (name, keys) ->
                        TextButton({ active.write(keys) }) { Text(name,fontFamily=FontFamily.Monospace) }
                    }
                    TextButton({ clipboard.getText()?.text?.take(8192)?.let { active.emulator?.paste(it) } }) { Text("Paste") }
                }
                TextButton({ terminal.close() }) { Text("End session") }
            }
        }
    }
}
