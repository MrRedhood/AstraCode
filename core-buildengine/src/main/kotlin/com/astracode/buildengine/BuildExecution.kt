package com.astracode.buildengine

import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class BuildTaskKind {
    BUILD,
    TEST,
    CLEAN,
    CUSTOM,
}

enum class BuildOutputStream {
    STDOUT,
    STDERR,
}

sealed interface BuildExecutionEvent {
    data class Started(val taskName: String, val command: List<String>) : BuildExecutionEvent
    data class Output(val stream: BuildOutputStream, val text: String) : BuildExecutionEvent
    data class Finished(
        val exitCode: Int,
        val durationMillis: Long,
        val outputTruncated: Boolean,
    ) : BuildExecutionEvent
    data class TimedOut(val timeoutMillis: Long) : BuildExecutionEvent
    data object Cancelled : BuildExecutionEvent
    data class Failed(val message: String) : BuildExecutionEvent
}

data class BuildExecutionProfile(
    val taskName: String,
    val kind: BuildTaskKind,
    val workspaceRoot: File,
    val workingDirectory: File,
    val command: List<String>,
    val environment: Map<String, String> = emptyMap(),
    val javaHome: File? = null,
    val timeoutMillis: Long = 15 * 60 * 1_000L,
    val maximumOutputCharacters: Int = 256 * 1024,
) {
    init {
        require(taskName.isNotBlank() && taskName.length <= 120)
        require(command.isNotEmpty() && command.size <= 128)
        require(command.all { it.isNotBlank() && '\u0000' !in it })
        require(timeoutMillis in 1..(24 * 60 * 60 * 1_000L))
        require(maximumOutputCharacters in 1_024..(4 * 1024 * 1024))
        require(environment.size <= 128)
        require(environment.all { (key, value) ->
            ENVIRONMENT_KEY.matches(key) && '\u0000' !in value && value.length <= 16 * 1024
        })
    }

    private companion object {
        val ENVIRONMENT_KEY = Regex("[A-Za-z_][A-Za-z0-9_]*")
    }
}

data class BuildExecutionResult(
    val taskName: String,
    val exitCode: Int?,
    val timedOut: Boolean,
    val cancelled: Boolean,
    val durationMillis: Long,
    val output: String,
    val outputTruncated: Boolean,
    val failureMessage: String? = null,
) {
    val succeeded: Boolean
        get() = exitCode == 0 && !timedOut && !cancelled && failureMessage == null
}

class BuildCancellationToken {
    private val cancelled = AtomicBoolean(false)

    val isCancelled: Boolean get() = cancelled.get()

    fun cancel(): Boolean = cancelled.compareAndSet(false, true)
}

// Manual Gradle runs are tied to the selected private checkout, never a linked
// or special wrapper path. The host rechecks this immediately before launch.
fun reviewedGradleWrapper(workspaceRoot:File):File?=runCatching{
    val root=workspaceRoot.canonicalFile
    val wrapper=File(root,"gradlew")
    require(root.isDirectory&&wrapper.canonicalFile==wrapper.absoluteFile&&
        Files.isRegularFile(wrapper.toPath(),LinkOption.NOFOLLOW_LINKS))
    wrapper
}.getOrNull()

/**
 * Runs a command in an approved workspace directory. The workspace boundary is
 * a path validation boundary, not an OS sandbox: children run with the Android
 * app's UID and platform permissions.
 */
class BuildProcessRunner {
    fun run(
        profile: BuildExecutionProfile,
        cancellation: BuildCancellationToken = BuildCancellationToken(),
        onEvent: (BuildExecutionEvent) -> Unit = {},
    ): BuildExecutionResult {
        val startedAt = System.nanoTime()
        val output = BoundedBuildOutput(profile.maximumOutputCharacters)
        val acceptingOutput=AtomicBoolean(true)
        var process: Process? = null
        var session: BuildProcessSession? = null
        var readers: List<Future<*>> = emptyList()
        val readerPool = Executors.newFixedThreadPool(2) { runnable ->
            Thread(runnable, "astracode-build-output").apply { isDaemon = true }
        }
        var exitCode: Int? = null
        var timedOut = false
        var cancelled = false
        var failure: String? = null
        var interrupted = false

        fun emit(event: BuildExecutionEvent) {
            runCatching { onEvent(event) }
        }

        try {
            val workspaceRoot = profile.workspaceRoot.canonicalFile
            require(workspaceRoot.isDirectory) { "The workspace root does not exist" }
            val workingDirectory = profile.workingDirectory.canonicalFile
            require(workingDirectory.isDirectory) { "The build working directory does not exist" }
            require(isWithin(workspaceRoot, workingDirectory)) {
                "The build working directory is outside the approved workspace"
            }

            val javaHome = profile.javaHome?.canonicalFile
            if (javaHome != null) {
                require(javaHome.isDirectory) { "The selected JDK directory does not exist" }
                val java = File(javaHome, "bin/java")
                require(java.isFile && java.canExecute()) {
                    "The selected JDK does not contain an executable bin/java"
                }
            }
            if(cancellation.isCancelled){
                cancelled=true
            }else{
                // Fail closed before running project commands if a verified owned local process group is unavailable.
                val owned=BuildProcessSession()
                session=owned
                val builder=ProcessBuilder(owned.command(profile.command)).directory(workingDirectory)
                val environment=builder.environment()
                profile.environment.forEach { (key, value) -> environment[key] = value }
                if(javaHome!=null){
                    environment["JAVA_HOME"]=javaHome.absolutePath
                    environment["PATH"]=File(javaHome,"bin").absolutePath+File.pathSeparator+environment["PATH"].orEmpty()
                }
                owned.configure(environment)
                val activeProcess=builder.start()
                process=activeProcess
                val secrets=collectSensitiveValues(profile)
                readers=listOf(
                    readerPool.submit(Callable {
                        copyOutput(activeProcess.inputStream,BuildOutputStream.STDOUT,output,BuildOutputRedactor(secrets),acceptingOutput,::emit)
                    }),
                    readerPool.submit(Callable {
                        copyOutput(activeProcess.errorStream,BuildOutputStream.STDERR,output,BuildOutputRedactor(secrets),acceptingOutput,::emit)
                    })
                )
                val verified=owned.awaitIdentity(activeProcess,cancellation)
                if(cancellation.isCancelled){
                    cancelled=true
                }else{
                    check(verified){"Could not verify a local isolated build process group. No project command was started."}
                    // The trusted session shell remains alive until cleanup; the task itself never receives the control pipe.
                    owned.activate(activeProcess)
                    emit(BuildExecutionEvent.Started(profile.taskName,redactCommand(profile.command)))
                    val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(profile.timeoutMillis)
                    while(true){
                        if(cancellation.isCancelled){cancelled=true;break}
                        if(System.nanoTime()>=deadline){timedOut=true;break}
                        exitCode=owned.readExit()
                        if(exitCode!=null)break
                        check(activeProcess.isAlive){"The isolated build session exited without a verified task receipt"}
                        activeProcess.waitFor(30,TimeUnit.MILLISECONDS)
                    }
                }
            }
        } catch(error:Exception){
            interrupted=error is InterruptedException||Thread.currentThread().isInterrupted
            if(interrupted){
                // Complete cleanup before restoring interruption; Process.waitFor would otherwise abort it immediately.
                Thread.interrupted()
                cancelled=true
            }else{
                failure=error.message?:error.javaClass.simpleName
            }
        } finally {
            val owned=session
            val active=process
            if(owned!=null&&active!=null){
                // Keep the control pipe open until group identity is checked and the group has been signaled.
                // Closing it first would allow the trusted anchor shell to exit, defeating PID-reuse protection.
                val cleaned=runCatching{owned.finish(active)}.getOrDefault(false)
                if(!cleaned&&owned.wasActivated){
                    failure=(failure?.let{it+"; "}.orEmpty())+"Build process-group cleanup could not be verified."
                }
            }else if(active!=null){
                runCatching{active.destroyForcibly()}
            }
            if(cancellation.isCancelled)cancelled=true
            val fullyDrained=awaitReaders(readers)
            acceptingOutput.set(false)
            if(!fullyDrained)output.markTruncated()
            readerPool.shutdownNow()
            active?.let{
                runCatching{it.outputStream.close()}
                runCatching{it.inputStream.close()}
                runCatching{it.errorStream.close()}
            }
            owned?.close()
            if(cancellation.isCancelled||Thread.currentThread().isInterrupted)cancelled=true
            if(interrupted)Thread.currentThread().interrupt()
        }

        val duration=elapsedMillis(startedAt)
        val snapshot=output.snapshot()
        when{
            cancelled->emit(BuildExecutionEvent.Cancelled)
            timedOut->emit(BuildExecutionEvent.TimedOut(profile.timeoutMillis))
            failure!=null->emit(BuildExecutionEvent.Failed(failure.orEmpty()))
            exitCode!=null->emit(BuildExecutionEvent.Finished(exitCode,duration,snapshot.truncated))
        }
        return BuildExecutionResult(profile.taskName,exitCode,timedOut,cancelled,duration,snapshot.text,snapshot.truncated,failure)
    }

    private fun copyOutput(
        stream: InputStream,
        source: BuildOutputStream,
        output: BoundedBuildOutput,
        redactor: BuildOutputRedactor,
        acceptingOutput:AtomicBoolean,
        onEvent: (BuildExecutionEvent) -> Unit,
    ) {
        fun publish(chunk: String) {
            if(chunk.isEmpty()||!acceptingOutput.get())return
            output.append(chunk)
            if(acceptingOutput.get())runCatching { onEvent(BuildExecutionEvent.Output(source, chunk)) }
        }
        InputStreamReader(stream, StandardCharsets.UTF_8).buffered().use { reader: BufferedReader ->
            val buffer = CharArray(4_096)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                publish(redactor.append(String(buffer, 0, count)))
            }
        }
        publish(redactor.finish())
    }

    private fun redactCommand(command: List<String>): List<String> {
        val result = mutableListOf<String>()
        var redactNext = false
        command.forEach { argument ->
            if (redactNext) {
                result += "<redacted>"
                redactNext = false
            } else {
                val equalIndex = argument.indexOf('=')
                val name = if (equalIndex >= 0) argument.substring(0, equalIndex) else argument
                if (isSensitiveArgumentName(name)) {
                    if (equalIndex >= 0) {
                        result += argument.substring(0, equalIndex + 1) + "<redacted>"
                    } else {
                        result += argument
                        redactNext = true
                    }
                } else {
                    result += argument
                }
            }
        }
        if (redactNext) result += "<missing>"
        return result
    }

    private fun collectSensitiveValues(profile: BuildExecutionProfile): List<String> {
        val secrets = linkedSetOf<String>()
        profile.environment.forEach { (key, value) ->
            if (isSensitiveName(key) && value.isNotEmpty()) secrets += value
        }
        var redactNext = false
        profile.command.forEach { argument ->
            if (redactNext) {
                if (argument.isNotEmpty()) secrets += argument
                redactNext = false
            } else {
                val equalIndex = argument.indexOf('=')
                val name = if (equalIndex >= 0) argument.substring(0, equalIndex) else argument
                if (isSensitiveArgumentName(name)) {
                    if (equalIndex >= 0) {
                        val value = argument.substring(equalIndex + 1)
                        if (value.isNotEmpty()) secrets += value
                    } else {
                        redactNext = true
                    }
                }
            }
        }
        return secrets.sortedByDescending { it.length }
    }

    private fun isSensitiveName(value: String): Boolean =
        SENSITIVE_NAME.containsMatchIn(value) &&
            !value.contains("_FILE", ignoreCase = true) &&
            !value.contains("_PATH", ignoreCase = true)

    private fun isSensitiveArgumentName(value: String): Boolean =
        value.startsWith("-") && isSensitiveName(value)


    /** One deadline for both streams. A reader that cannot finish (for example
     * a deliberately separate process session holding a pipe) is incomplete
     * output evidence, even when the actual foreground command returned exit 0. */
    private fun awaitReaders(readers:List<Future<*>>):Boolean{
        val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(READER_JOIN_TIMEOUT_MS)
        var complete=true
        for(future in readers){
            try{
                if(future.isDone)future.get()
                else{
                    val remaining=deadline-System.nanoTime()
                    if(remaining<=0L){complete=false;continue}
                    future.get(remaining,TimeUnit.NANOSECONDS)
                }
            }catch(interrupted:InterruptedException){
                Thread.currentThread().interrupt();complete=false
            }catch(_:Exception){complete=false}
        }
        return complete
    }

    private fun isWithin(root: File, child: File): Boolean {
        val rootPath = root.toPath().normalize()
        val childPath = child.toPath().normalize()
        return childPath == rootPath || childPath.startsWith(rootPath)
    }

    private fun elapsedMillis(startedAtNanos: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)

    private companion object {
        const val READER_JOIN_TIMEOUT_MS = 3_000L
        val SENSITIVE_NAME = Regex(
            "(?i)(password|passphrase|token|secret|credential|api[-_]?key|signing.*key)",
        )
    }
}


/** A trusted session leader remains alive on its private control pipe until the parent
 * verifies and terminates the whole owned POSIX process group. No project command runs
 * before both the outer wrapper and the new session have a verified /proc identity.
 * Android API 26 and JVM hosts use existing OS sh/setsid/kill utilities rather than
 * unavailable Java ProcessHandle APIs. A script that deliberately creates a *new*
 * session can escape this normal process-group boundary; this is not an OS sandbox. */
private class BuildProcessSession : Closeable {
    private data class ProcIdentity(val pid:Int,val parent:Int,val group:Int,val session:Int,val startTicks:Long)
    private data class Identity(val outer:ProcIdentity,val leader:ProcIdentity)

    private val shell=listOf("/system/bin/sh","/bin/sh").firstOrNull{File(it).canExecute()}
        ?:error("No compatible shell for an isolated build session")
    private val launcher=utility("setsid")
    private val signal=utility("kill")
    private val directory=Files.createTempDirectory(File(System.getProperty("java.io.tmpdir")).canonicalFile.toPath(),"astra-build-session-")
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
        listOf(shell,"-c",OUTER_SCRIPT,"astracode-build-supervisor")+launcher+
            listOf(shell,"-c",LEADER_SCRIPT,"astracode-build-session")+original

    fun configure(environment:MutableMap<String,String>){
        // Overwrite any caller-supplied values for these internal channels. The scripts unset
        // them before executing the user command and never pass control tokens via its stdin.
        // The trusted system shell/setsid must never inherit caller loader or
        // shell-init overrides before the process identity handshake. Preserve
        // the exact original values only in the activated worker subshell.
        for(key in WORKER_ONLY_ENV){
            val saved="ASTRACODE_BUILD_SAVED_"+key
            environment.remove(saved)
            environment.remove(key)?.let{environment[saved]=it}
        }
        environment["ASTRACODE_BUILD_OUTER_PID"]=outerReceipt.toString()
        environment["ASTRACODE_BUILD_LEADER_PID"]=leaderReceipt.toString()
        environment["ASTRACODE_BUILD_EXIT_STATUS"]=exitReceipt.toString()
        environment["ASTRACODE_BUILD_ACTIVATE"]=activation
    }

    fun awaitIdentity(process:Process,cancellation:BuildCancellationToken):Boolean{
        val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(3_000)
        while(process.isAlive&&!cancellation.isCancelled&&System.nanoTime()<deadline){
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
        val reviewed=requireNotNull(identity){"Missing isolated build identity"}
        check(process.isAlive&&sameGroup(reviewed)){"Build session changed before activation"}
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
                ?:error("Required isolated build utility is not available: "+name)
        }
        // Positional arguments only: no project command or path is interpolated into shell source.
        // Noninteractive shell job control is off; explicit stdin redirection preserves the parent
        // pipe for the trusted session leader. Its actual worker receives /dev/null instead.
        val OUTER_SCRIPT=listOf(
            "printf '%s\\n' \"\$\$\" > \"\$ASTRACODE_BUILD_OUTER_PID\" || exit 125",
            "unset ASTRACODE_BUILD_OUTER_PID",
            "exec 3<&0",
            "\"\$@\" <&3 3<&- &",
            "launcher=\$!",
            "exec 3<&-",
            "wait \"\$launcher\" 2>/dev/null",
            "exit \$?"
        ).joinToString("\n")
        val LEADER_SCRIPT=listOf(
            "pidfile=\$ASTRACODE_BUILD_LEADER_PID",
            "receipt=\$ASTRACODE_BUILD_EXIT_STATUS",
            "expected=\$ASTRACODE_BUILD_ACTIVATE",
            "unset ASTRACODE_BUILD_LEADER_PID ASTRACODE_BUILD_EXIT_STATUS ASTRACODE_BUILD_ACTIVATE",
            "printf '%s\\n' \"\$\$\" > \"\$pidfile\" || exit 125",
            "IFS= read -r approval || exit 125",
            "[ \"\$approval\" = \"\$expected\" ] || exit 125",
            "unset approval expected pidfile",
            "(",
            "if [ \"\${ASTRACODE_BUILD_SAVED_BASH_ENV+x}\" = x ]; then export BASH_ENV=\"\$ASTRACODE_BUILD_SAVED_BASH_ENV\"; fi",
            "unset ASTRACODE_BUILD_SAVED_BASH_ENV",
            "if [ \"\${ASTRACODE_BUILD_SAVED_ENV+x}\" = x ]; then export ENV=\"\$ASTRACODE_BUILD_SAVED_ENV\"; fi",
            "unset ASTRACODE_BUILD_SAVED_ENV",
            "if [ \"\${ASTRACODE_BUILD_SAVED_LD_LIBRARY_PATH+x}\" = x ]; then export LD_LIBRARY_PATH=\"\$ASTRACODE_BUILD_SAVED_LD_LIBRARY_PATH\"; fi",
            "unset ASTRACODE_BUILD_SAVED_LD_LIBRARY_PATH",
            "if [ \"\${ASTRACODE_BUILD_SAVED_LD_PRELOAD+x}\" = x ]; then export LD_PRELOAD=\"\$ASTRACODE_BUILD_SAVED_LD_PRELOAD\"; fi",
            "unset ASTRACODE_BUILD_SAVED_LD_PRELOAD",
            "if [ \"\${ASTRACODE_BUILD_SAVED_LD_AUDIT+x}\" = x ]; then export LD_AUDIT=\"\$ASTRACODE_BUILD_SAVED_LD_AUDIT\"; fi",
            "unset ASTRACODE_BUILD_SAVED_LD_AUDIT",
            "if [ \"\${ASTRACODE_BUILD_SAVED_LD_DEBUG+x}\" = x ]; then export LD_DEBUG=\"\$ASTRACODE_BUILD_SAVED_LD_DEBUG\"; fi",
            "unset ASTRACODE_BUILD_SAVED_LD_DEBUG",
            "if [ \"\${ASTRACODE_BUILD_SAVED_LD_DEBUG_OUTPUT+x}\" = x ]; then export LD_DEBUG_OUTPUT=\"\$ASTRACODE_BUILD_SAVED_LD_DEBUG_OUTPUT\"; fi",
            "unset ASTRACODE_BUILD_SAVED_LD_DEBUG_OUTPUT",
            "if [ \"\${ASTRACODE_BUILD_SAVED_GCONV_PATH+x}\" = x ]; then export GCONV_PATH=\"\$ASTRACODE_BUILD_SAVED_GCONV_PATH\"; fi",
            "unset ASTRACODE_BUILD_SAVED_GCONV_PATH",
            "if [ \"\${ASTRACODE_BUILD_SAVED_GLIBC_TUNABLES+x}\" = x ]; then export GLIBC_TUNABLES=\"\$ASTRACODE_BUILD_SAVED_GLIBC_TUNABLES\"; fi",
            "unset ASTRACODE_BUILD_SAVED_GLIBC_TUNABLES",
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

/**
 * Redacts known secret values even when a value is split between read chunks.
 * A suffix is retained until the next chunk so a partial secret is never emitted.
 */
internal class BuildOutputRedactor(secrets: List<String>) {
    // Longest-first prevents a shorter prefix secret from exposing the tail of a longer one.
    private val values = secrets.filter { it.isNotEmpty() }
        .distinct()
        .sortedByDescending { it.length }
    private val carryLength = values.maxOfOrNull { it.length } ?: 1
    private val pending = StringBuilder()

    fun append(chunk: String): String {
        if (chunk.isNotEmpty()) pending.append(chunk)
        var safeSourceLength = (pending.length - carryLength + 1).coerceAtLeast(0)

        // InputStreamReader may split a supplementary Unicode character between reads.
        // Keep its high surrogate until the matching low surrogate arrives.
        if (
            safeSourceLength > 0 &&
            Character.isHighSurrogate(pending[safeSourceLength - 1]) &&
            (
                safeSourceLength == pending.length ||
                    Character.isLowSurrogate(pending[safeSourceLength])
                )
        ) {
            safeSourceLength--
        }
        return emitSafePrefix(safeSourceLength)
    }

    fun finish(): String = emitSafePrefix(pending.length)

    private fun emitSafePrefix(limit: Int): String {
        if (limit <= 0) return ""
        val result = StringBuilder()
        var position = 0
        while (position < limit) {
            val secret = values.firstOrNull { pending.startsWith(it, position) }
            if (secret != null) {
                if (position + secret.length > limit) break
                result.append("<redacted>")
                position += secret.length
            } else {
                result.append(pending[position])
                position++
            }
        }
        pending.delete(0, position)
        return result.toString()
    }
}

data class BoundedBuildOutputSnapshot(
    val text: String,
    val truncated: Boolean,
)

/** Thread-safe tail buffer so long build logs cannot grow without limit. */
class BoundedBuildOutput(private val maximumCharacters: Int) {
    private val lock = Any()
    private val content = StringBuilder()
    private var hasTruncated = false

    init {
        require(maximumCharacters in 1..(4 * 1024 * 1024))
    }

    fun append(value: String) {
        if (value.isEmpty()) return
        synchronized(lock) {
            if (value.length >= maximumCharacters) {
                val discardedExisting = content.isNotEmpty()
                val start = safeTailStart(value, value.length - maximumCharacters)
                content.setLength(0)
                content.append(value, start, value.length)
                if (discardedExisting || value.length > maximumCharacters) {
                    hasTruncated = true
                }
                return
            }

            content.append(value)
            if (content.length > maximumCharacters) {
                val removeCount = safeTailStart(content, content.length - maximumCharacters)
                content.delete(0, removeCount)
                hasTruncated = true
            }
        }
    }

    internal fun markTruncated(){synchronized(lock){hasTruncated=true}}

    fun snapshot(): BoundedBuildOutputSnapshot = synchronized(lock) {
        BoundedBuildOutputSnapshot(content.toString(), hasTruncated)
    }

    // Prefer retaining a complete surrogate pair over splitting a visible character.
    // This can keep at most one extra UTF-16 code unit in the tail.
    private fun safeTailStart(value: CharSequence, proposedStart: Int): Int =
        if (
            proposedStart > 0 &&
            proposedStart < value.length &&
            Character.isLowSurrogate(value[proposedStart]) &&
            Character.isHighSurrogate(value[proposedStart - 1])
        ) {
            proposedStart - 1
        } else {
            proposedStart
        }
}

data class BuildTaskHandle(
    val cancellation: BuildCancellationToken,
    val result: Future<BuildExecutionResult>,
) {
    fun cancel(): Boolean = cancellation.cancel()
}

/** Owns bounded worker concurrency for build and test tasks. */
class BuildTaskCoordinator(
    private val runner: BuildProcessRunner = BuildProcessRunner(),
    maximumConcurrentTasks: Int = 1,
) : Closeable {
    private val executor = Executors.newFixedThreadPool(maximumConcurrentTasks.coerceIn(1, 2)) { runnable ->
        Thread(runnable, "astracode-build-task").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    private val handles = java.util.Collections.synchronizedSet(mutableSetOf<BuildCancellationToken>())

    fun submit(
        profile: BuildExecutionProfile,
        onEvent: (BuildExecutionEvent) -> Unit = {},
    ): BuildTaskHandle {
        check(!closed.get()) { "The build task coordinator is closed" }
        val token = BuildCancellationToken()
        handles += token
        val future = executor.submit(Callable {
            try {
                runner.run(profile, token, onEvent)
            } finally {
                handles -= token
            }
        })
        return BuildTaskHandle(token, future)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(handles) { handles.forEach { it.cancel() } }
        executor.shutdownNow()
        runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
    }
}
