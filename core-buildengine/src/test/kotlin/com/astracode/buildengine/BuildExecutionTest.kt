package com.astracode.buildengine

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuildExecutionTest {
    @Test
    fun capturesStdoutAndStderrAndPreservesExitCode() {
        val root = java.nio.file.Files.createTempDirectory("astracode-build-").toFile()
        try {
            assumeShellAvailable()
            val result = BuildProcessRunner().run(
                profile(
                    root,
                    listOf("/bin/sh", "-c", "printf 'out'; printf 'err' >&2; exit 7"),
                ),
            )
            assertEquals(7, result.exitCode)
            assertFalse(result.succeeded)
            assertTrue(result.output.contains("out"))
            assertTrue(result.output.contains("err"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun timesOutLongRunningBuildCommand() {
        val root = java.nio.file.Files.createTempDirectory("astracode-build-").toFile()
        try {
            assumeShellAvailable()
            val result = BuildProcessRunner().run(
                profile(
                    root,
                    listOf("/bin/sh", "-c", "exec sleep 5"),
                    timeoutMillis = 250,
                ),
            )
            assertTrue(result.timedOut)
            assertFalse(result.succeeded)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsWorkingDirectoryOutsideWorkspace() {
        val root = java.nio.file.Files.createTempDirectory("astracode-build-").toFile()
        try {
            val result = BuildProcessRunner().run(
                BuildExecutionProfile(
                    taskName = "outside-path",
                    kind = BuildTaskKind.CUSTOM,
                    workspaceRoot = root,
                    workingDirectory = root.parentFile,
                    command = listOf("/bin/true"),
                ),
            )
            assertTrue(result.failureMessage.orEmpty().contains("outside"))
            assertFalse(result.succeeded)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun redactsEnvironmentSecretsFromStoredAndStreamedOutput() {
        val root = java.nio.file.Files.createTempDirectory("astracode-build-").toFile()
        try {
            assumeShellAvailable()
            val streamed = StringBuilder()
            val result = BuildProcessRunner().run(
                profile(
                    root,
                    listOf("/bin/sh", "-c", "printf '%s' \"\$API_TOKEN\""),
                    environment = mapOf("API_TOKEN" to "secret-value-123"),
                ),
            ) { event ->
                if (event is BuildExecutionEvent.Output) streamed.append(event.text)
            }
            assertTrue(result.succeeded)
            assertFalse(result.output.contains("secret-value-123"))
            assertFalse(streamed.contains("secret-value-123"))
            assertTrue(result.output.contains("<redacted>"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun boundedOutputKeepsOnlyTheLatestCharacters() {
        val output = BoundedBuildOutput(8)
        output.append("first-")
        output.append("second")
        val snapshot = output.snapshot()
        assertEquals("t-second", snapshot.text)
        assertTrue(snapshot.truncated)
    }

    @Test
    fun redactorHandlesSecretsSplitAcrossReadChunks() {
        val redactor = BuildOutputRedactor(listOf("token123"))
        assertEquals("", redactor.append("abc-to"))
        assertEquals("abc-", redactor.append("ken123-xyz").take(4))
        assertEquals("<redacted>-xyz", redactor.finish())
    }

    @Test
    fun redactorPassesThroughWhenNoSecretsAreConfigured() {
        val redactor = BuildOutputRedactor(emptyList())
        assertEquals("ordinary build output", redactor.append("ordinary build output"))
        assertEquals("", redactor.finish())
    }


    @Test
    fun redactorPrefersLongerSecretsWhenOneSecretPrefixesAnother() {
        val redactor = BuildOutputRedactor(listOf("abc", "abcd"))
        assertEquals("", redactor.append("abcd"))
        assertEquals("", redactor.append("!"))
        assertEquals("<redacted>!", redactor.finish())
    }

    @Test
    fun redactorWithholdsAnIncompleteSupplementaryUnicodeCharacterBetweenChunks() {
        val redactor = BuildOutputRedactor(emptyList())
        assertEquals("A", redactor.append("A\uD83D"))
        assertEquals("😀B", redactor.append("\uDE00B"))
        assertEquals("", redactor.finish())
    }

    @Test
    fun redactorHandlesAnEmptySecretAlongsideRealSecrets() {
        val redactor = BuildOutputRedactor(listOf("", "token"))
        val output = redactor.append("before-to") +
            redactor.append("ken-after") +
            redactor.finish()
        assertEquals("before-<redacted>-after", output)
    }

    @Test
    fun boundedOutputKeepsOnlyTheTailOfOneVeryLargeChunk() {
        val output = BoundedBuildOutput(8)
        output.append("x".repeat(200_000) + "TAIL")
        val snapshot = output.snapshot()
        assertEquals("xxxxTAIL", snapshot.text)
        assertTrue(snapshot.truncated)
    }

    @Test
    fun boundedOutputDoesNotMarkAnExactCapacityWriteAsTruncated() {
        val output = BoundedBuildOutput(4)
        output.append("1234")
        assertEquals("1234", output.snapshot().text)
        assertFalse(output.snapshot().truncated)
    }

    @Test
    fun boundedOutputPreservesSupplementaryCharactersAtTheTailBoundary() {
        val output = BoundedBuildOutput(2)
        output.append("123456😀x")
        assertEquals("😀x", output.snapshot().text)
        assertEquals(3, output.snapshot().text.length)
        assertTrue(output.snapshot().truncated)
    }

    @Test
    fun boundedOutputReturnsDetachedSnapshotsAndKeepsTruncationSticky() {
        val output = BoundedBuildOutput(3)
        output.append("abc")
        val first = output.snapshot()
        output.append("d")
        val second = output.snapshot()

        assertEquals("abc", first.text)
        assertFalse(first.truncated)
        assertEquals("bcd", second.text)
        assertTrue(second.truncated)
    }

    @Test
    fun boundedOutputRemainsBoundedDuringConcurrentAppends() {
        val output = BoundedBuildOutput(64)
        val workers = List(4) {
            Thread {
                repeat(500) { output.append("item") }
            }.apply { start() }
        }
        workers.forEach { it.join() }

        val snapshot = output.snapshot()
        assertTrue(snapshot.text.length <= 65)
        assertTrue(snapshot.truncated)
    }


    @Test
    fun timeoutStopsAnOrdinaryDescendantBeforeItCanWrite(){
        val root=java.nio.file.Files.createTempDirectory("astra-build-group-timeout").toFile()
        try{
            assumeShellAvailable()
            val result=BuildProcessRunner().run(profile(root,listOf("/bin/sh","-c",
                "(sleep 1; printf orphan > orphan-marker) & wait"),timeoutMillis=150))
            assertTrue(result.timedOut)
            assertEquals(null,result.failureMessage)
            Thread.sleep(1200)
            assertFalse(File(root,"orphan-marker").exists(),"Timed-out build must not leave its ordinary child running")
        }finally{root.deleteRecursively()}
    }

    @Test
    fun explicitCancellationStopsAnOwnedDescendant(){
        val root=java.nio.file.Files.createTempDirectory("astra-build-group-cancel").toFile()
        val token=BuildCancellationToken()
        val started=File(root,"started-marker")
        val waiter=Thread{
            val deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4)
            while(!started.exists()&&System.nanoTime()<deadline)Thread.sleep(10)
            token.cancel()
        }
        try{
            assumeShellAvailable()
            waiter.start()
            val result=BuildProcessRunner().run(profile(root,listOf("/bin/sh","-c",
                "printf started > started-marker; (sleep 1; printf orphan > orphan-marker) & wait")),token)
            waiter.join(4500)
            assertTrue(started.exists(),"The fixture command must actually start before cancellation")
            assertTrue(result.cancelled)
            assertEquals(null,result.failureMessage)
            Thread.sleep(1200)
            assertFalse(File(root,"orphan-marker").exists(),"Cancelled build must not leave its ordinary child running")
        }finally{
            token.cancel();if(waiter.isAlive)waiter.join(4500)
            root.deleteRecursively()
        }
    }

    @Test
    fun successfulWrapperReceiptAlsoCleansOrdinaryBackgroundChildAndPreservesExit(){
        val root=java.nio.file.Files.createTempDirectory("astra-build-group-done").toFile()
        try{
            assumeShellAvailable()
            val result=BuildProcessRunner().run(profile(root,listOf("/bin/sh","-c",
                "(sleep 1; printf orphan > orphan-marker) & printf done; exit 7")))
            assertEquals(7,result.exitCode)
            assertEquals(null,result.failureMessage)
            assertTrue(result.output.contains("done"))
            assertFalse(result.output.contains("Killed"),"Trusted session cleanup must not look like a compiler error")
            Thread.sleep(1200)
            assertFalse(File(root,"orphan-marker").exists(),"Task completion must clean ordinary descendants")
        }finally{root.deleteRecursively()}
    }

    @Test
    fun loaderOverridesReachOnlyTheActualWorkerAfterTrustedSessionActivation(){
        val root=java.nio.file.Files.createTempDirectory("astra-build-loader").toFile()
        try{
            assumeShellAvailable()
            val missing=File(root,"synthetic-no-such-loader.so").absolutePath
            val result=BuildProcessRunner().run(profile(root,listOf("/bin/sh","-c","printf 'worker'"),
                environment=mapOf("LD_PRELOAD" to missing,"ASTRACODE_BUILD_ACTIVATE" to "caller-cannot-set-control")))
            assertTrue(result.succeeded)
            assertTrue(result.output.contains("worker"))
            // GNU/Linux emits one missing-preload warning for the worker exec.
            // Outer supervisor, setsid and trusted leader must emit none.
            if(System.getProperty("os.name").contains("Linux",true))
                assertEquals(1,result.output.lineSequence().count{it.contains("synthetic-no-such-loader.so")})
        }finally{root.deleteRecursively()}
    }

    @Test
    fun manualGradleWrapperMustBeAnOrdinaryPrivateWorkspaceFile(){
        val root=java.nio.file.Files.createTempDirectory("astra-build-wrapper").toFile()
        val outside=java.nio.file.Files.createTempFile("astra-outside-wrapper",".sh").toFile()
        try{
            assertEquals(null,reviewedGradleWrapper(root))
            val wrapper=File(root,"gradlew")
            wrapper.writeText("#!/bin/sh\n")
            assertEquals(wrapper.canonicalFile,reviewedGradleWrapper(root))
            wrapper.delete()
            java.nio.file.Files.createSymbolicLink(wrapper.toPath(),outside.toPath())
            assertEquals(null,reviewedGradleWrapper(root))
            java.nio.file.Files.delete(wrapper.toPath())
            val nested=File(root,"actual").apply{writeText("#!/bin/sh\n")}
            java.nio.file.Files.createSymbolicLink(wrapper.toPath(),nested.toPath())
            assertEquals(null,reviewedGradleWrapper(root))
            java.nio.file.Files.delete(wrapper.toPath())
            wrapper.mkdir()
            assertEquals(null,reviewedGradleWrapper(root))
        }finally{root.deleteRecursively();outside.delete()}
    }

    @Test
    fun incompleteReaderDrainUsesOneDeadlineAndMarksOutputTruncated(){
        val root=java.nio.file.Files.createTempDirectory("astra-build-output-cutoff").toFile()
        try{
            assumeShellAvailable()
            org.junit.jupiter.api.Assumptions.assumeTrue(File("/usr/bin/setsid").canExecute())
            // A deliberately separate, short-lived session is outside the
            // verified ordinary process group. Do not signal it; demonstrate
            // inherited-pipe cutoff and truthful incomplete output instead.
            val result=BuildProcessRunner().run(profile(root,listOf("/bin/sh","-c",
                "(/usr/bin/setsid /bin/sh -c 'printf started > escaped-started; sleep 6; printf late-output') & while [ ! -f escaped-started ]; do sleep 0.01; done; printf done; exit 0")))
            assertEquals(0,result.exitCode)
            assertTrue(result.succeeded)
            assertTrue(result.output.contains("done"))
            assertFalse(result.output.contains("late-output"))
            assertTrue(result.outputTruncated,"Incomplete pipe capture must never claim a complete log")
            assertTrue(File(root,"escaped-started").isFile)
            assertTrue(result.durationMillis<5000,"Reader joins must share one bounded deadline")
            Thread.sleep(3500) // the synthetic separate session expires on its own
        }finally{root.deleteRecursively()}
    }

    private fun profile(
        root: File,
        command: List<String>,
        timeoutMillis: Long = 5_000,
        environment: Map<String, String> = emptyMap(),
    ) = BuildExecutionProfile(
        taskName = "test-build",
        kind = BuildTaskKind.TEST,
        workspaceRoot = root,
        workingDirectory = root,
        command = command,
        environment = environment,
        timeoutMillis = timeoutMillis,
        maximumOutputCharacters = 8_192,
    )

    private fun assumeShellAvailable() {
        org.junit.jupiter.api.Assumptions.assumeTrue(File("/bin/sh").canExecute())
    }
}
