package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.astracode.connectors.AiProvider
import kotlinx.coroutines.*
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/** Keep requests inside the device, on a port allocated for this app process. */
internal object LocalInference {
    private var server: Process? = null
    private var port = 0
    private val models = setOf("qwen2.5-coder:0.5b","qwen2.5-coder:1.5b","deepseek-r1:1.5b")
    @Synchronized fun start(context: Context): Int {
        if (server?.isAlive == true) return port
        val shell = TermuxShell.get(context)
        check(shell.developer && File("/data/data/com.astracode/tx/usr/bin/ollama").canExecute()) {
            "Set up local models first. Requires the direct build with online packages."
        }
        port = java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val builder = ProcessBuilder(shell.bash,"-c","exec ollama serve").directory(shell.home)
        builder.environment().apply {
            putAll(shell.environment(shell.home))
            put("OLLAMA_HOST","127.0.0.1:$port")
            put("OLLAMA_NO_CLOUD","1")
            put("OLLAMA_NUM_PARALLEL","1")
            put("OLLAMA_MAX_LOADED_MODELS","1")
            put("OLLAMA_CONTEXT_LENGTH","8192")
            put("OLLAMA_KEEP_ALIVE","2m")
        }
        val process = builder.redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
        process.outputStream.close()
        try {
            repeat(100) {
                check(process.isAlive) { "Ollama stopped. Check CPU compatibility and free memory." }
                if (runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1",port),100) } }.isSuccess &&
                    !process.waitFor(150,TimeUnit.MILLISECONDS)) {
                    server = process
                    return port
                }
                Thread.sleep(100)
            }
            error("Local AI startup timed out")
        } catch (error: Throwable) {
            process.destroyForcibly()
            throw error
        }
    }

    @Synchronized fun stop() {
        server?.destroy()
        server = null
    }
    @Synchronized fun setup(context: Context, model: String) {
        require(model in models)
        val shell = TermuxShell.get(context)
        require(shell.developer && shell.abi in setOf("arm64-v8a","x86_64")) {
            "Ollama requires a 64-bit direct install with package support"
        }
        val runner = shell.runner(shell.home)
        if (!File("/data/data/com.astracode/tx/usr/bin/ollama").canExecute()) {
            check(runner.execute("pkg install -y ollama",timeoutMillis=900000).succeeded) {
                "Ollama installation failed. Check network, storage and package availability in Toolchains."
            }
        }
        val address = start(context)
        check(runner.execute("OLLAMA_HOST=127.0.0.1:$address ollama pull $model",timeoutMillis=900000).succeeded) {
            "Model download failed. Check storage or retry to resume."
        }
    }
}

@Composable
internal fun LocalSetup(provider: AiProvider, refresh: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<String?>(null) }
    val qwen = provider == AiProvider.QWEN_LOCAL
    Note("Automatic tools and result feedback. Runs on this phone with local Ollama. Choose an installed model below or download one.")
    if (busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Note("Installing local AI. Keep this panel open.")
    } else {
        Row {
            TextButton({ chosen = if (qwen) "qwen2.5-coder:1.5b" else "deepseek-r1:1.5b" }) { Text("Get 1.5B") }
            if (qwen) TextButton({ chosen = "qwen2.5-coder:0.5b" }) { Text("Get 0.5B") }
            TextButton({ scope.launch { withContext(Dispatchers.IO) { LocalInference.stop() }; error = "Stopped. Selecting a model starts it again." } }) { Text("Stop") }
        }
    }
    if (error.isNotBlank()) Note(error)
    chosen?.let { model ->
        AlertDialog(onDismissRequest = { chosen = null },title = { Text("Install $model") },
            text = { Text("Install Ollama from Termux packages and download the model to app storage. Allow about 1 GB for 1.5B or 400 MB for 0.5B plus the runtime. Requires a supported 64-bit direct build. Small models may miss instructions.") },
            confirmButton = { TextButton({
                chosen = null
                busy = true
                error = ""
                scope.launch {
                    try {
                        runInterruptible(Dispatchers.IO) { LocalInference.setup(context,model) }
                        refresh()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Setup failed" }
                    finally { busy = false }
                }
            }) { Text("Install") } },dismissButton = { TextButton({ chosen = null }) { Text("Cancel") } })
    }
}
