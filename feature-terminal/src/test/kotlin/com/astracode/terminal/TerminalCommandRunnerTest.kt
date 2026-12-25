package com.astracode.terminal

import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TerminalCommandRunnerTest {
    @Test
    fun runsCommandsAndCapturesBothStreams() {
        val root = Files.createTempDirectory("astracode-terminal").toFile()
        try {
            val runner = TerminalCommandRunner(root, shellOverride = "/bin/sh")
            val result = runner.execute("printf 'out'; printf 'err' >&2; exit 7")
            assertEquals("out", result.standardOutput)
            assertEquals("err", result.standardError)
            assertEquals(7, result.exitCode)
            assertTrue(!result.succeeded)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun refusesWorkingDirectoriesOutsideTheWorkspace() {
        val root = Files.createTempDirectory("astracode-terminal-root").toFile()
        val outside = Files.createTempDirectory("astracode-terminal-outside").toFile()
        try {
            val runner = TerminalCommandRunner(root, shellOverride = "/bin/sh")
            assertFailsWith<SecurityException> {
                runner.execute("pwd", outside)
            }
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun capsCombinedCapturedOutputAcrossBothStreams() {
        val root = Files.createTempDirectory("astracode-terminal-output").toFile()
        try {
            val runner = TerminalCommandRunner(
                root,
                maxOutputCharacters = 20,
                shellOverride = "/bin/sh",
            )
            val stdout=StringBuffer()
            val stderr=StringBuffer()
            val result=runner.executeStreaming("printf 'abcdefghijklmnopqrstuvwxyz'; printf 'ABCDEFGHIJKLMNOPQRSTUVWXYZ' >&2",
                onOutputChunk={stream,text->if(stream==TerminalOutputStream.STDOUT)stdout.append(text)else stderr.append(text)})
            assertEquals(20,result.standardOutput.length+result.standardError.length)
            assertEquals(result.standardOutput,stdout.toString())
            assertEquals(result.standardError,stderr.toString())
            assertTrue(result.outputTruncated)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun cappedSupplementaryCharacterNeverLeavesBrokenPrefixOrResumesAfterOmission() {
        val root = Files.createTempDirectory("astracode-terminal-unicode-cap").toFile()
        try {
            val chunks = java.util.Collections.synchronizedList(mutableListOf<String>())
            val runner = TerminalCommandRunner(root, maxOutputCharacters = 2, shellOverride = "/bin/sh")
            val result = runner.executeStreaming("printf 'a😀tail'",
                onOutputChunk = { stream, text -> if (stream == TerminalOutputStream.STDOUT) chunks.add(text) })
            assertTrue(result.succeeded)
            assertTrue(result.outputTruncated)
            assertEquals("a", result.standardOutput)
            assertEquals("a", chunks.joinToString(""))
            chunks.forEach { assertEquals(it, it.encodeToByteArray(throwOnInvalidSequence = true).decodeToString()) }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun supplementaryCharactersAcrossReadBoundariesRemainIntactInEachStreamedChunk() {
        val root = Files.createTempDirectory("astracode-terminal-unicode-read").toFile()
        try {
            val stdout = java.util.Collections.synchronizedList(mutableListOf<String>())
            val stderr = java.util.Collections.synchronizedList(mutableListOf<String>())
            val runner = TerminalCommandRunner(root, shellOverride = "/bin/sh")
            val result = runner.executeStreaming(
                "printf '%04095d' 0; printf '😀終'; printf '%04095d' 0 >&2; printf '🚀界' >&2",
                onOutputChunk = { stream, text ->
                    if (stream == TerminalOutputStream.STDOUT) stdout.add(text) else stderr.add(text)
                },
            )
            assertTrue(result.succeeded)
            assertTrue(!result.outputTruncated)
            val prefix = "0".repeat(4095)
            assertEquals(prefix + "😀終", result.standardOutput)
            assertEquals(prefix + "🚀界", result.standardError)
            assertEquals(result.standardOutput, stdout.joinToString(""))
            assertEquals(result.standardError, stderr.joinToString(""))
            (stdout + stderr).forEach {
                assertEquals(it, it.encodeToByteArray(throwOnInvalidSequence = true).decodeToString())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun timeoutTerminatesBackgroundChildProcesses() {
        val root = Files.createTempDirectory("astracode-terminal-timeout").toFile()
        try {
            val runner = TerminalCommandRunner(root, shellOverride = "/bin/sh")
            val marker = File(root, "timeout-child-finished")
            val result = runner.execute(
                "(sleep 1; printf done > '${marker.absolutePath}') & wait",
                timeoutMillis = 200L,
            )

            assertTrue(result.timedOut)
            Thread.sleep(1_200L)
            assertTrue(!marker.exists(), "A background child survived the timed-out command")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun normalCommandExitDoesNotWaitForInheritedBackgroundOutputPipes() {
        val root = Files.createTempDirectory("astracode-terminal-pipes").toFile()
        try {
            val runner = TerminalCommandRunner(root, shellOverride = "/bin/sh")
            val startedAt = System.nanoTime()
            val result = runner.execute("(sleep 3; printf late-output) & exit 0")
            val durationMillis = (System.nanoTime() - startedAt) / 1_000_000L

            assertEquals(0, result.exitCode)
            assertTrue(
                durationMillis < 2_000L,
                "Output readers waited for a background process to close inherited pipes ($durationMillis ms)",
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun normalCommandExitCleansUpDetachedBackgroundChildren() {
        val root = Files.createTempDirectory("astracode-terminal-background").toFile()
        try {
            val runner = TerminalCommandRunner(root, shellOverride = "/bin/sh")
            val marker = File(root, "background-child-finished")
            val result = runner.execute(
                "(sleep 1; printf done > '${marker.absolutePath}') >/dev/null 2>&1 & exit 0",
            )

            assertEquals(0, result.exitCode)
            Thread.sleep(1_200L)
            assertTrue(!marker.exists(), "A background child survived its parent shell")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun interruptionTerminatesChildrenAndRestoresInterruptFlag() {
        val root = Files.createTempDirectory("astracode-terminal-interrupt").toFile()
        try {
            val runner = TerminalCommandRunner(root, shellOverride = "/bin/sh")
            val started = File(root, "interrupt-child-started")
            val marker = File(root, "interrupt-child-finished")
            val observedFailure = AtomicReference<Throwable?>(null)
            val interruptRestored = AtomicBoolean(false)
            val worker = Thread {
                try {
                    runner.execute(
                        "(printf started > '${started.absolutePath}'; sleep 2; printf done > '${marker.absolutePath}') & wait",
                    )
                } catch (failure: Throwable) {
                    observedFailure.set(failure)
                    interruptRestored.set(Thread.currentThread().isInterrupted)
                }
            }

            worker.start()
            val deadline = System.nanoTime() + 3_000_000_000L
            while (!started.exists() && worker.isAlive && System.nanoTime() < deadline) {
                Thread.sleep(10L)
            }
            assertTrue(started.exists(), "The background command did not start")
            worker.interrupt()
            worker.join(3_000L)

            assertTrue(!worker.isAlive, "Interrupted terminal execution did not finish")
            assertTrue(observedFailure.get() is InterruptedException)
            assertTrue(interruptRestored.get(), "The caller's interrupt flag was not restored")
            Thread.sleep(2_200L)
            assertTrue(!marker.exists(), "A child process survived interrupted execution")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun structuredStatusArrivesBeforeCompletionAndSurvivesRetainedOutputCap() {
        val root=Files.createTempDirectory("astracode-terminal-status").toFile()
        try{
            val first=java.util.concurrent.CountDownLatch(1)
            val lines=java.util.Collections.synchronizedList(mutableListOf<String>())
            val response=AtomicReference<TerminalCommandResult?>()
            val worker=Thread{
                response.set(TerminalCommandRunner(root,maxOutputCharacters=12,shellOverride="/bin/sh").execute(
                    "printf 'dlstatus:1:25:Downloading\\n'; sleep 1; yes x | tr -d '\\n' | head -c 5000; printf '\\ndlstatus:2:99:Downloading\\n'",
                    onOutputLine={line->lines.add(line);if(line.startsWith("dlstatus:1:"))first.countDown()}))
            }
            worker.start()
            assertTrue(first.await(3,java.util.concurrent.TimeUnit.SECONDS),"Progress must arrive while process is running")
            assertTrue(worker.isAlive)
            worker.join(5000)
            assertTrue(!worker.isAlive)
            assertTrue(response.get()!!.outputTruncated)
            assertEquals(listOf("dlstatus:1:25:Downloading","dlstatus:2:99:Downloading"),lines.toList())
        }finally{root.deleteRecursively()}
    }
    @Test fun completedCommandCleansAnAlreadyRunningRedirectedChildBeforeReportingSuccess(){
        val root=Files.createTempDirectory("astracode-terminal-anchored").toFile()
        try{
            val runner=TerminalCommandRunner(root,shellOverride="/bin/sh")
            val result=runner.execute("(printf started > child-started; sleep 1; printf late > child-finished) >/dev/null 2>&1 & while [ ! -f child-started ]; do sleep 0.01; done; printf 'done'; exit 0")
            assertTrue(result.succeeded)
            assertEquals("done",result.standardOutput)
            assertTrue(File(root,"child-started").isFile,"The ordinary descendant must start before the reviewed shell exits")
            Thread.sleep(1250L)
            assertTrue(!File(root,"child-finished").exists(),"A redirected descendant wrote after the successful one-shot receipt")
        }finally{root.deleteRecursively()}
    }

    @Test fun workerShellInitIsPreservedButNeverRunsInsideTrustedSupervisor(){
        val bash=File("/bin/bash")
        if(!bash.canExecute())return
        val root=Files.createTempDirectory("astracode-terminal-worker-env").toFile()
        try{
            val init=File(root,"init.sh").apply{writeText("printf 'init\\n' >> init-count\nexport TEST_PROFILE=restored\n")}
            val runner=TerminalCommandRunner(root,shellOverride=bash.absolutePath,shellEnvironment=mapOf(
                "BASH_ENV" to init.absolutePath,
                "ASTRACODE_TERMINAL_OUTER_PID" to File(root,"fake-pid").absolutePath,
                "ASTRACODE_TERMINAL_ACTIVATE" to "fake",
            ))
            val result=runner.execute("printf '%s:%s' \"\$TEST_PROFILE\" \"\${ASTRACODE_TERMINAL_ACTIVATE-unset}\"")
            assertTrue(result.succeeded)
            assertEquals("restored:unset",result.standardOutput)
            assertEquals(listOf("init"),File(root,"init-count").readLines())
            assertTrue(!File(root,"fake-pid").exists())
        }finally{root.deleteRecursively()}
    }

    @Test fun liveChunksFromBothStreamsArriveBeforeExitAndMatchRetainedText(){
        val root=Files.createTempDirectory("astra-terminal-live").toFile()
        val stdout=StringBuffer();val stderr=StringBuffer()
        val first=java.util.concurrent.CountDownLatch(2)
        val seenOut=AtomicBoolean(false);val seenErr=AtomicBoolean(false)
        val result=AtomicReference<TerminalCommandResult?>()
        val failure=AtomicReference<Throwable?>()
        val worker=Thread{
            try{
                result.set(TerminalCommandRunner(root,shellOverride="/bin/sh").executeStreaming(
                    "printf 'stdout-first'; printf 'stderr-first' >&2; sleep 2; printf '/stdout-last'; printf '/stderr-last' >&2",
                    onOutputChunk={stream,text->
                        if(stream==TerminalOutputStream.STDOUT){stdout.append(text);if(stdout.toString().contains("stdout-first")&&seenOut.compareAndSet(false,true))first.countDown()}
                        else{stderr.append(text);if(stderr.toString().contains("stderr-first")&&seenErr.compareAndSet(false,true))first.countDown()}
                    }))
            }catch(error:Throwable){failure.set(error)}
        }
        try{
            worker.start()
            assertTrue(first.await(3,java.util.concurrent.TimeUnit.SECONDS),"Both actual streams must arrive while the process runs")
            assertTrue(worker.isAlive)
            assertTrue(!stdout.toString().contains("stdout-last"))
            assertTrue(!stderr.toString().contains("stderr-last"))
            worker.join(5000)
            assertTrue(!worker.isAlive)
            failure.get()?.let{throw AssertionError("Live shell failed",it)}
            val receipt=requireNotNull(result.get())
            assertTrue(receipt.succeeded)
            assertEquals("stdout-first/stdout-last",stdout.toString())
            assertEquals("stderr-first/stderr-last",stderr.toString())
            assertEquals(receipt.standardOutput,stdout.toString())
            assertEquals(receipt.standardError,stderr.toString())
        }finally{if(worker.isAlive){worker.interrupt();worker.join(5000)};root.deleteRecursively()}
    }

    @Test fun interruptedProcessKeepsOnlyActuallyDeliveredPartialChunks(){
        val root=Files.createTempDirectory("astra-terminal-live-cancel").toFile()
        val stdout=StringBuffer();val stderr=StringBuffer()
        val first=java.util.concurrent.CountDownLatch(2)
        val seenOut=AtomicBoolean(false);val seenErr=AtomicBoolean(false)
        val failure=AtomicReference<Throwable?>()
        val worker=Thread{
            try{TerminalCommandRunner(root,shellOverride="/bin/sh").executeStreaming(
                "printf before-out; printf before-err >&2; sleep 8; printf after-out; printf after-err >&2",
                onOutputChunk={stream,text->
                    if(stream==TerminalOutputStream.STDOUT){stdout.append(text);if(stdout.toString().contains("before-out")&&seenOut.compareAndSet(false,true))first.countDown()}
                    else{stderr.append(text);if(stderr.toString().contains("before-err")&&seenErr.compareAndSet(false,true))first.countDown()}
                })}
            catch(error:Throwable){failure.set(error)}
        }
        try{
            worker.start()
            assertTrue(first.await(3,java.util.concurrent.TimeUnit.SECONDS))
            worker.interrupt();worker.join(5000)
            assertTrue(!worker.isAlive)
            assertTrue(failure.get() is InterruptedException)
            assertEquals("before-out",stdout.toString())
            assertEquals("before-err",stderr.toString())
        }finally{if(worker.isAlive){worker.interrupt();worker.join(5000)};root.deleteRecursively()}
    }

}
