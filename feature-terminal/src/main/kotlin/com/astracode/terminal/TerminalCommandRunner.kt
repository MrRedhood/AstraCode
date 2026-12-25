package com.astracode.terminal

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

enum class TerminalOutputStream { STDOUT, STDERR }

data class TerminalCommandResult(
    val command: String,
    val workingDirectory: String,
    val exitCode: Int?,
    val standardOutput: String,
    val standardError: String,
    val timedOut: Boolean,
    val outputTruncated: Boolean,
    val durationMillis: Long,
) {
    val succeeded: Boolean get() = !timedOut && exitCode == 0
}

private data class CapturedOutput(
    val text: String,
    val truncated: Boolean,
)

private class OutputBudget(maxCharacters: Int) {
    private val remaining = AtomicInteger(maxCharacters)

    // The shared cap is expressed in UTF-16 code units. Never reserve only
    // the first half of a supplementary Unicode character.
    fun takePrefix(characters: CharArray, requested: Int): Int {
        while (true) {
            val available = remaining.get()
            if (available <= 0 || requested <= 0) return 0
            var granted = minOf(available, requested)
            if (granted < requested && characters[granted - 1].isHighSurrogate() &&
                characters[granted].isLowSurrogate()) granted--
            if (remaining.compareAndSet(available, available - granted)) return granted
        }
    }
}

/**
 * Executes user-entered commands as the Android app's normal UID.
 *
 * The workspace is the initial working directory, not a filesystem sandbox:
 * shell commands can access any paths allowed by the app's Android permissions.
 * On Android this uses /system/bin/sh and OS-provided utilities (normally
 * Toybox). It is deliberately not described as a full Linux distribution:
 * PRoot, a Linux root filesystem, package managers and PTY-backed TUI programs
 * require a separate, device-compatible userland installation.
 *
 * Commands run in a verified, anchored process session. On every one-shot exit,
 * including successful runs, ordinary descendants are terminated before returning.
 * Interactive PTYs and deliberately persistent services use separate mechanisms.
 * A program that deliberately creates a new session is outside this boundary.
 */
class TerminalCommandRunner(
    workspaceRoot: File,
    private val maxOutputCharacters: Int = 128 * 1024,
    private val maximumTimeoutMillis: Long = 120_000L,
    shellOverride: String? = null,
    private val shellEnvironment: Map<String,String> = emptyMap(),
) {
    val workspaceRoot: File = workspaceRoot.canonicalFile
    val shellPath: String = shellOverride ?: detectShell()

    val shellDescription: String
        get() = if (shellPath == "/system/bin/sh") {
            "Android system shell (/system/bin/sh)"
        } else {
            "POSIX shell ($shellPath)"
        }

    init {
        require(maxOutputCharacters > 0) { "maxOutputCharacters must be positive" }
        require(maximumTimeoutMillis > 0) { "maximumTimeoutMillis must be positive" }
        this.workspaceRoot.mkdirs()
        require(this.workspaceRoot.isDirectory) { "Terminal workspace is not a directory" }
        require(File(shellPath).canExecute()) { "Shell executable is not available: $shellPath" }
    }

    @Throws(Exception::class)
    fun execute(
        command:String,
        workingDirectory:File=workspaceRoot,
        timeoutMillis:Long=60_000L,
        // Opt-in, bounded stdout lines for structured machine status. Called on the capture thread.
        onOutputLine:((String)->Unit)?=null,
    ):TerminalCommandResult=executeObserved(command,workingDirectory,timeoutMillis,null,onOutputLine)

    /** Same owned command execution, with bounded stdout/stderr text delivered
     * on the reader threads as received. The accepted characters are also the
     * retained result; no synthetic percentage or duplicate final output.
     */
    @Throws(Exception::class)
    fun executeStreaming(
        command:String,
        workingDirectory:File=workspaceRoot,
        timeoutMillis:Long=60_000L,
        onOutputChunk:(TerminalOutputStream,String)->Unit,
        onOutputLine:((String)->Unit)?=null,
    ):TerminalCommandResult=executeObserved(command,workingDirectory,timeoutMillis,onOutputChunk,onOutputLine)

    private fun executeObserved(command:String,workingDirectory:File,timeoutMillis:Long,
        onOutputChunk:((TerminalOutputStream,String)->Unit)?,onOutputLine:((String)->Unit)?):TerminalCommandResult{
        require(command.isNotBlank()) { "Enter a command first" }
        require(command.length <= 8_192) { "The command is too long" }
        require(timeoutMillis in 100L..maximumTimeoutMillis) { "The command timeout is outside the allowed range" }

        val cwd = workingDirectory.canonicalFile
        if (!isInsideWorkspace(cwd)) {
            throw SecurityException("The terminal working directory must remain inside the selected workspace")
        }
        if (!cwd.isDirectory) {
            throw IllegalArgumentException("The terminal working directory does not exist")
        }

        val startedAt = System.nanoTime()
        val temporaryDirectory = File(workspaceRoot, ".tmp")
        if (!temporaryDirectory.exists() && !temporaryDirectory.mkdirs()) {
            throw IOException("Could not create the terminal temporary directory")
        }
        if (!temporaryDirectory.isDirectory || temporaryDirectory.canonicalFile != temporaryDirectory.absoluteFile) {
            throw IOException("The terminal temporary path must be a regular workspace directory")
        }
        val owned=TerminalOwnedSession()
        val process=try {
            ProcessBuilder(owned.command(listOf(shellPath,"-c",command)))
                .directory(cwd)
                .apply {
                    val env=environment()
                    env["HOME"]=workspaceRoot.absolutePath
                    env["TMPDIR"]=temporaryDirectory.absolutePath
                    val existingPath=env["PATH"].orEmpty()
                    env["PATH"]=listOf("/system/bin","/system/xbin","/usr/bin","/bin",existingPath)
                        .filter{it.isNotBlank()}.distinct().joinToString(File.pathSeparator)
                    env.putAll(shellEnvironment)
                    owned.configure(env)
                }.start()
        }catch(failure:Exception){owned.close();throw failure}

        val readers = Executors.newFixedThreadPool(2) { runnable ->
            Thread(runnable, "astracode-terminal-output").apply { isDaemon = true }
        }
        val outputBudget = OutputBudget(maxOutputCharacters)
        val stdoutFuture = readers.submit(Callable {
            capture(process.inputStream,outputBudget,onOutputLine,onOutputChunk?.let{observe->{text:String->observe(TerminalOutputStream.STDOUT,text)}})
        })
        val stderrFuture = readers.submit(Callable {
            capture(process.errorStream,outputBudget,onChunk=onOutputChunk?.let{observe->{text:String->observe(TerminalOutputStream.STDERR,text)}})
        })

        var timedOut=false
        var exitCode:Int?=null
        var result:TerminalCommandResult?=null
        var failure:Exception?=null
        var cleanupAttempted=false

        fun cleanup(){
            if(cleanupAttempted)return
            cleanupAttempted=true
            // Keep the control pipe open until the exact live group identity has been
            // rechecked and signaled. Cancellation must not interrupt this cleanup.
            val interrupted=Thread.interrupted()
            try{
                if(!owned.finish(process))throw IOException("Terminal process-group cleanup could not be verified")
            }finally{if(interrupted)Thread.currentThread().interrupt()}
        }

        try {
            if(!owned.awaitIdentity(process)){
                throw IOException("Could not verify an isolated terminal process session. No command started.")
            }
            owned.activate(process)
            val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while(true){
                if(Thread.currentThread().isInterrupted)throw InterruptedException("Terminal command cancelled")
                if(System.nanoTime()>=deadline){timedOut=true;break}
                exitCode=owned.readExit()
                if(exitCode!=null)break
                if(!process.isAlive)throw IOException("Terminal session exited without a verified command receipt")
                process.waitFor(30,TimeUnit.MILLISECONDS)
            }

            // Even successful commands may leave ordinary descendants with both output
            // streams redirected. Clean the exact live group before reporting an exit.
            cleanup()
            if(Thread.currentThread().isInterrupted)throw InterruptedException("Terminal command cancelled")
            val outputDeadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(OUTPUT_DRAIN_TIMEOUT_MILLIS)
            var stdout=awaitCapture(stdoutFuture,outputDeadline,"stdout")
            var stderr=awaitCapture(stderrFuture,outputDeadline,"stderr")
            if(stdout==null||stderr==null){
                // A deliberately escaped session is not safe to signal. Bound output
                // capture without guessing an unrelated process ID.
                closeQuietly(process.inputStream)
                closeQuietly(process.errorStream)
                val cleanupDeadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(OUTPUT_CLEANUP_TIMEOUT_MILLIS)
                stdout=stdout?:awaitCapture(stdoutFuture,cleanupDeadline,"stdout")
                stderr=stderr?:awaitCapture(stderrFuture,cleanupDeadline,"stderr")
            }

            val capturedStdout=stdout?:CapturedOutput("[stdout capture did not stop after process cleanup]",true)
            val capturedStderr=stderr?:CapturedOutput("[stderr capture did not stop after process cleanup]",true)
            result=TerminalCommandResult(
                command=command,workingDirectory=cwd.absolutePath,
                exitCode=if(timedOut)null else exitCode,
                standardOutput=capturedStdout.text,standardError=capturedStderr.text,
                timedOut=timedOut,outputTruncated=capturedStdout.truncated||capturedStderr.truncated,
                durationMillis=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-startedAt),
            )
        }catch(exception:Exception){
            failure=exception
        }finally{
            try{cleanup()}catch(cleanupFailure:Exception){
                if(failure==null)failure=cleanupFailure else failure.addSuppressed(cleanupFailure)
            }
            closeQuietly(process.outputStream)
            closeQuietly(process.inputStream)
            closeQuietly(process.errorStream)
            stdoutFuture.cancel(true);stderrFuture.cancel(true);readers.shutdownNow()
            try{readers.awaitTermination(READER_SHUTDOWN_TIMEOUT_MILLIS,TimeUnit.MILLISECONDS)}
            catch(interrupted:InterruptedException){
                Thread.currentThread().interrupt()
                if(failure==null)failure=interrupted else failure.addSuppressed(interrupted)
            }
            owned.close()
        }

        if(failure!=null){
            if(failure is InterruptedException)Thread.currentThread().interrupt()
            throw failure
        }
        return result?:throw IllegalStateException("Terminal command did not produce a result")
    }

    private fun awaitCapture(
        future: Future<CapturedOutput>,
        deadlineNanos: Long,
        streamName: String,
    ): CapturedOutput? {
        return try {
            if (!future.isDone) {
                val remaining = deadlineNanos - System.nanoTime()
                if (remaining <= 0L) return null
                future.get(remaining, TimeUnit.NANOSECONDS)
            } else {
                future.get()
            }
        } catch (_: TimeoutException) {
            null
        } catch (failure: ExecutionException) {
            CapturedOutput("[$streamName capture failed: ${failure.cause?.message ?: "unknown error"}]", true)
        } catch (_: CancellationException) {
            CapturedOutput("[$streamName capture cancelled]", true)
        }
    }

    private fun isInsideWorkspace(candidate: File): Boolean {
        val root = workspaceRoot.absolutePath
        val path = candidate.absolutePath
        return path == root || path.startsWith(root + File.separator)
    }

    private fun capture(input: InputStream, budget: OutputBudget, onLine: ((String) -> Unit)? = null,
        onChunk:((String)->Unit)?=null): CapturedOutput {
        // Keep streaming independent of the retained-output cap. Never buffer a huge line.
        val line = StringBuilder(256)
        var oversized = false
        fun emit() {
            if (!oversized && line.isNotEmpty()) runCatching { onLine?.invoke(line.toString()) }
            line.setLength(0)
            oversized = false
        }
        val output = StringBuilder(minOf(maxOutputCharacters, 8_192))
        var truncated = false
        InputStreamReader(input, StandardCharsets.UTF_8).use { reader ->
            // InputStreamReader may return the first UTF-16 unit of a
            // supplementary character at the end of an otherwise full read.
            // Carry it into the next read rather than publish invalid chunks.
            val buffer = CharArray(4_097)
            var carry = 0
            fun consume(count: Int) {
                if (onLine != null) for (i in 0 until count) {
                    val ch = buffer[i]
                    if (ch == '\r' || ch == '\n') emit()
                    else if (!oversized) {
                        if (line.length < 4096) line.append(ch) else {
                            oversized = true
                            line.setLength(0)
                        }
                    }
                }
                // Once this stream loses a prefix character, do not later
                // append a suffix just because one unused unit remains.
                if (!truncated) {
                    val accepted = budget.takePrefix(buffer, count)
                    if (accepted > 0) {
                        output.append(buffer, 0, accepted)
                        if (onChunk != null) runCatching { onChunk(String(buffer, 0, accepted)) }
                    }
                    if (accepted < count) truncated = true
                }
            }
            while (true) {
                val read = reader.read(buffer, carry, 4_096)
                if (read < 0) {
                    // The UTF-8 decoder normally completes every surrogate
                    // pair, replacing malformed byte sequences. Do not expose
                    // an isolated high surrogate if EOF is reached with one.
                    if (carry > 0) {
                        buffer[0] = '\uFFFD'
                        consume(1)
                    }
                    break
                }
                if (read == 0) continue
                val total = carry + read
                carry = if (buffer[total - 1].isHighSurrogate()) 1 else 0
                consume(total - carry)
                if (carry > 0) buffer[0] = buffer[total - 1]
            }
        }
        if (onLine != null) emit()
        return CapturedOutput(output.toString(), truncated)
    }

    private fun closeQuietly(closeable: Closeable) {
        runCatching { closeable.close() }
    }

    private fun detectShell(): String {
        val candidates = listOf("/system/bin/sh", "/bin/sh")
        return candidates.firstOrNull { File(it).canExecute() }
            ?: throw IllegalStateException("No supported system shell was found on this device")
    }

    companion object {
        private const val OUTPUT_DRAIN_TIMEOUT_MILLIS = 1_000L
        private const val OUTPUT_CLEANUP_TIMEOUT_MILLIS = 500L
        private const val READER_SHUTDOWN_TIMEOUT_MILLIS = 500L
    }
}

/** An owned session leader remains alive on a private control pipe until Java
 * validates and signals the original process group. The worker never inherits the
 * control pipe or identity receipts. No native task starts until identity is proven. */
private class TerminalOwnedSession : Closeable {
    private data class ProcIdentity(val pid:Int,val parent:Int,val group:Int,val session:Int,val startTicks:Long)
    private data class Identity(val outer:ProcIdentity,val leader:ProcIdentity)

    private val shell=listOf("/system/bin/sh","/bin/sh").firstOrNull{File(it).canExecute()}
        ?:error("No compatible shell for an isolated terminal session")
    private val launcher=utility("setsid")
    private val signal=utility("kill")
    private val directory=Files.createTempDirectory(File(System.getProperty("java.io.tmpdir")).canonicalFile.toPath(),"astra-terminal-session-")
    private val outerReceipt=directory.resolve("outer.pid")
    private val leaderReceipt=directory.resolve("leader.pid")
    private val exitReceipt=directory.resolve("exit.status")
    val activation=UUID.randomUUID().toString()
    private var identity:Identity?=null
    var wasActivated=false
        private set

    init{
        try{
            Files.createFile(outerReceipt);Files.createFile(leaderReceipt);Files.createFile(exitReceipt)
        }catch(error:Exception){close();throw error}
    }

    fun command(original:List<String>):List<String> =
        listOf(shell,"-c",OUTER_SCRIPT,"astracode-terminal-supervisor")+launcher+
            listOf(shell,"-c",LEADER_SCRIPT,"astracode-terminal-session")+original

    fun configure(environment:MutableMap<String,String>){
        // Overwrite any caller-supplied values for these internal channels. The scripts unset
        // them before executing the user command and never pass control tokens via its stdin.
        // Keep runtime loader and shell-init configuration out of the trusted
        // system supervisor; restore these only inside the actual worker subshell.
        for(key in WORKER_ONLY_ENV){
            val saved="ASTRACODE_TERMINAL_SAVED_"+key
            environment.remove(saved)
            environment.remove(key)?.let{environment[saved]=it}
        }
        environment["ASTRACODE_TERMINAL_OUTER_PID"]=outerReceipt.toString()
        environment["ASTRACODE_TERMINAL_LEADER_PID"]=leaderReceipt.toString()
        environment["ASTRACODE_TERMINAL_EXIT_STATUS"]=exitReceipt.toString()
        environment["ASTRACODE_TERMINAL_ACTIVATE"]=activation
    }

    fun awaitIdentity(process:Process):Boolean{
        val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(3_000)
        while(process.isAlive&&System.nanoTime()<deadline){
            val outer=readPid(outerReceipt)?.let(::procIdentity)
            val leader=readPid(leaderReceipt)?.let(::procIdentity)
            if(outer!=null&&leader!=null&&leader.parent==outer.pid&&leader.pid!=outer.pid&&
                leader.group==leader.pid&&leader.session==leader.pid){
                identity=Identity(outer,leader);return true
            }
            Thread.sleep(10L)
        }
        return false
    }

    fun activate(process:Process){
        val reviewed=requireNotNull(identity){"Missing isolated terminal identity"}
        check(process.isAlive&&sameGroup(reviewed)){"Terminal session changed before activation"}
        // Mark conservatively before writing: if flushing fails after a complete token was
        // received, cleanup still treats the group as potentially running.
        wasActivated=true
        process.outputStream.write((activation+"\n").toByteArray(StandardCharsets.UTF_8))
        process.outputStream.flush()
    }

    fun readExit():Int? {
        val raw=readReceipt(exitReceipt)?:return null
        if(!raw.matches(Regex("[0-9]{1,3}\\n")))return null
        return raw.trim().toIntOrNull()?.takeIf{it in 0..255}
    }

    /** Do not issue a negative-PID signal unless the anchored leader is the exact
     * process whose parent, session, group and start ticks were checked at activation.
     * The leader waits on its still-open control pipe even after the task writes its exit
     * receipt, so normal completion and cancellation both clean ordinary descendants. */
    fun finish(process:Process):Boolean{
        var signaled=!wasActivated
        try{
            val reviewed=identity
            if(reviewed!=null&&sameGroup(reviewed)){
                signaled=killGroup(reviewed.leader.pid)
            }
        }finally{
            // If identity was not established, the command never received activation.
            // If identity is no longer verifiable, only terminate the actual wrapper handle.
            runCatching{process.outputStream.close()}
            if(process.isAlive&&!waitBounded(process,1_000)){
                runCatching{process.destroyForcibly()}
                waitBounded(process,1_000)
            }
        }
        return signaled&&!process.isAlive
    }

    private fun sameGroup(reviewed:Identity):Boolean{
        val nowOuter=procIdentity(reviewed.outer.pid)?:return false
        val nowLeader=procIdentity(reviewed.leader.pid)?:return false
        return nowOuter.startTicks==reviewed.outer.startTicks&&nowLeader.startTicks==reviewed.leader.startTicks&&
            nowLeader.parent==nowOuter.pid&&nowLeader.group==nowLeader.pid&&nowLeader.session==nowLeader.pid
    }

    private fun killGroup(id:Int):Boolean{
        require(id>1)
        val process=ProcessBuilder(signal+listOf("-KILL","--","-"+id))
            .redirectOutput(File("/dev/null")).redirectError(File("/dev/null")).start()
        return try{
            if(!waitBounded(process,1_000)){
                process.destroyForcibly();waitBounded(process,250);false
            }else process.exitValue()==0
        }finally{
            runCatching{process.outputStream.close()}
            runCatching{process.inputStream.close()}
            runCatching{process.errorStream.close()}
        }
    }

    private fun waitBounded(process:Process,millis:Long):Boolean{
        val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(millis)
        var interrupted=false
        try{
            while(process.isAlive){
                val remaining=deadline-System.nanoTime()
                if(remaining<=0L)return false
                try{if(process.waitFor(remaining,TimeUnit.NANOSECONDS))return true}
                catch(cancel:InterruptedException){interrupted=true}
            }
            return true
        }finally{if(interrupted)Thread.currentThread().interrupt()}
    }

    private fun readReceipt(path:java.nio.file.Path):String?=runCatching{
        require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path)<=64)
        Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use{input->
            val bytes=ByteArray(64);val count=input.read(bytes)
            if(count<=0||input.read()!=-1)null else String(bytes,0,count,StandardCharsets.US_ASCII)
        }
    }.getOrNull()
    private fun readPid(path:java.nio.file.Path):Int?{
        val raw=readReceipt(path)?:return null
        if(!raw.matches(Regex("[0-9]{1,10}\\n")))return null
        return raw.trim().toIntOrNull()?.takeIf{it>1}
    }
    private fun procIdentity(pid:Int):ProcIdentity?=runCatching{
        require(pid>1)
        val raw=File("/proc/"+pid+"/stat").readText()
        require(raw.startsWith(pid.toString()+" ("))
        val end=raw.lastIndexOf(')')
        require(end>0)
        // /proc/<pid>/stat's comm field can contain spaces or ')' characters.
        val fields=raw.substring(end+1).trim().split(Regex("\\s+"))
        require(fields.size>19)
        ProcIdentity(pid,fields[1].toInt(),fields[2].toInt(),fields[3].toInt(),fields[19].toLong()).also{require(it.startTicks>0)}
    }.getOrNull()

    override fun close(){
        listOf(outerReceipt,leaderReceipt,exitReceipt,directory).forEach{runCatching{Files.deleteIfExists(it)}}
    }

    private companion object {
        val WORKER_ONLY_ENV=listOf("BASH_ENV","ENV","LD_LIBRARY_PATH","LD_PRELOAD","LD_AUDIT","LD_DEBUG","LD_DEBUG_OUTPUT","GCONV_PATH","GLIBC_TUNABLES")
        fun utility(name:String):List<String>{
            val candidates=listOf(
                listOf("/system/bin/"+name),listOf("/system/bin/toybox",name),
                listOf("/usr/bin/"+name),listOf("/bin/"+name),
                listOf("/usr/bin/toybox",name),listOf("/bin/toybox",name)
            )
            return candidates.firstOrNull{File(it.first()).canExecute()}
                ?:error("Required isolated terminal utility is not available: "+name)
        }
        // Positional arguments only: no project command or path is interpolated into shell source.
        // Noninteractive shell job control is off; explicit stdin redirection preserves the parent
        // pipe for the trusted session leader. Its actual worker receives /dev/null instead.
        val OUTER_SCRIPT=listOf(
            "printf '%s\\n' \"\$\$\" > \"\$ASTRACODE_TERMINAL_OUTER_PID\" || exit 125",
            "unset ASTRACODE_TERMINAL_OUTER_PID",
            "exec 3<&0",
            "\"\$@\" <&3 3<&- &",
            "launcher=\$!",
            "exec 3<&-",
            "wait \"\$launcher\" 2>/dev/null",
            "exit \$?"
        ).joinToString("\n")
        val LEADER_SCRIPT=listOf(
            "pidfile=\$ASTRACODE_TERMINAL_LEADER_PID",
            "receipt=\$ASTRACODE_TERMINAL_EXIT_STATUS",
            "expected=\$ASTRACODE_TERMINAL_ACTIVATE",
            "unset ASTRACODE_TERMINAL_LEADER_PID ASTRACODE_TERMINAL_EXIT_STATUS ASTRACODE_TERMINAL_ACTIVATE",
            "printf '%s\\n' \"\$\$\" > \"\$pidfile\" || exit 125",
            "IFS= read -r approval || exit 125",
            "[ \"\$approval\" = \"\$expected\" ] || exit 125",
            "unset approval expected pidfile",
            "(",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_BASH_ENV+x}\" = x ]; then export BASH_ENV=\"\$ASTRACODE_TERMINAL_SAVED_BASH_ENV\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_BASH_ENV",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_ENV+x}\" = x ]; then export ENV=\"\$ASTRACODE_TERMINAL_SAVED_ENV\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_ENV",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_LD_LIBRARY_PATH+x}\" = x ]; then export LD_LIBRARY_PATH=\"\$ASTRACODE_TERMINAL_SAVED_LD_LIBRARY_PATH\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_LD_LIBRARY_PATH",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_LD_PRELOAD+x}\" = x ]; then export LD_PRELOAD=\"\$ASTRACODE_TERMINAL_SAVED_LD_PRELOAD\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_LD_PRELOAD",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_LD_AUDIT+x}\" = x ]; then export LD_AUDIT=\"\$ASTRACODE_TERMINAL_SAVED_LD_AUDIT\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_LD_AUDIT",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_LD_DEBUG+x}\" = x ]; then export LD_DEBUG=\"\$ASTRACODE_TERMINAL_SAVED_LD_DEBUG\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_LD_DEBUG",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_LD_DEBUG_OUTPUT+x}\" = x ]; then export LD_DEBUG_OUTPUT=\"\$ASTRACODE_TERMINAL_SAVED_LD_DEBUG_OUTPUT\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_LD_DEBUG_OUTPUT",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_GCONV_PATH+x}\" = x ]; then export GCONV_PATH=\"\$ASTRACODE_TERMINAL_SAVED_GCONV_PATH\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_GCONV_PATH",
            "if [ \"\${ASTRACODE_TERMINAL_SAVED_GLIBC_TUNABLES+x}\" = x ]; then export GLIBC_TUNABLES=\"\$ASTRACODE_TERMINAL_SAVED_GLIBC_TUNABLES\"; fi",
            "unset ASTRACODE_TERMINAL_SAVED_GLIBC_TUNABLES",
            "exec \"\$@\"",
            ") </dev/null &",
            "worker=\$!",
            "wait \"\$worker\"",
            "code=\$?",
            "printf '%s\\n' \"\$code\" > \"\$receipt\" || exit 125",
            // Stay in the group until the verified parent terminates it. EOF is a fail-safe
            // if the parent dies before sending activation/cleanup.
            "IFS= read -r keep || :",
            "exit \"\$code\""
        ).joinToString("\n")
    }
}
