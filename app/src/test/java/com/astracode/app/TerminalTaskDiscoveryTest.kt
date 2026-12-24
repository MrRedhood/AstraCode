package com.astracode.app

import com.astracode.terminal.TerminalCommandRunner
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TerminalTaskDiscoveryTest{
    @Test fun scannerReadsSupportedLiteralTasksWithoutExecutingOrPersistingBodies()=fixture{root->
        File(root,"package.json").writeText("""{"scripts":{"build":"touch npm-ran","test:unit":"echo unit","--unsafe":"touch sentinel","notString":42}}""")
        File(root,"Makefile").writeText("build:\n\t@touch make-ran\nVAR := value\n%.o: %.c\n.PHONY: build\n")
        File(root,"build.gradle.kts").writeText("tasks.register(\"checkLocal\") {}\n// tasks.register(\"notReal\")\n/*\ntasks.register(\"commented\")\n*/")
        val report=discoverTerminalProjectTasks(root)
        assertEquals(setOf("npm" to "build","npm" to "test:unit","make" to "build","gradle" to "checkLocal"),
            report.tasks.map{it.step.executable to it.name}.toSet())
        assertFalse(File(root,"npm-ran").exists());assertFalse(File(root,"make-ran").exists())
        val config=terminalDiscoveredRun(report.tasks.first{it.name=="test:unit"})
        assertEquals(listOf("--offline","run","test:unit"),config.steps.single().arguments)
        val encoded=encodeTerminalRunConfigs(listOf(config))
        assertFalse(encoded.contains("touch npm-ran"));assertFalse(encoded.contains("echo unit"))
        assertEquals(config,decodeTerminalRunConfigs(encoded).single())
        verifyTerminalTaskOrigin(config,root)
        assertTrue(runCatching{verifyTerminalTaskOrigin(config.copy(steps=listOf(config.steps.single().copy(arguments=listOf("run","build")))),root)}.isFailure)
    }
    @Test fun staleSameLengthManifestAndUnsafePathsAreRefused()=fixture{root->
        val manifest=File(root,"package.json")
        manifest.writeText("""{"scripts":{"test":"echo first"}}""")
        val imported=terminalDiscoveredRun(discoverTerminalProjectTasks(root).tasks.single())
        val stamp=manifest.lastModified()
        manifest.writeText("""{"scripts":{"test":"echo other"}}""");manifest.setLastModified(stamp)
        assertTrue(runCatching{verifyTerminalTaskOrigin(imported,root)}.isFailure)
        assertTrue(runCatching{terminalRunPreflight(imported,root){true}}.isFailure)
        val outside=Files.createTempFile("terminal-discover-outside",".json").toFile()
        try{
            outside.writeText("""{"scripts":{"outside":"echo forbidden"}}""")
            manifest.delete();Files.createSymbolicLink(manifest.toPath(),outside.toPath())
            assertTrue(discoverTerminalProjectTasks(root).tasks.isEmpty())
            assertTrue(runCatching{discoverTerminalProjectTasks(root,"../outside")}.isFailure)
            assertTrue(runCatching{verifyTerminalTaskOrigin(imported,root)}.isFailure)
        }finally{Files.deleteIfExists(manifest.toPath());outside.delete()}
        File(root,"Makefile").writeText("x".repeat(256*1024+1))
        assertTrue(discoverTerminalProjectTasks(root).notes.any{it.contains("skipped")})
    }
    @Test fun actualImportedMakeTargetRunsOnlyAfterReviewedTaskExecution()=fixture{root->
        Assume.assumeTrue(File("/usr/bin/make").canExecute()&&File("/usr/bin/setsid").canExecute()&&File("/bin/sh").canExecute())
        File(root,"Makefile").writeText("verify:\n\t@printf 'verified local task' > observed.txt\n")
        val config=terminalDiscoveredRun(discoverTerminalProjectTasks(root).tasks.single())
        assertFalse(File(root,"observed.txt").exists())
        val runner=TerminalCommandRunner(root,shellOverride="/bin/sh",maxOutputCharacters=32000,maximumTimeoutMillis=900000L)
        val engine=TerminalTaskRunner(root,{it=="make"}){step,command,cwd,line->
            runner.execute(command,cwd,timeoutMillis=step.timeoutSeconds*1000L,onOutputLine=line)
        }
        val result=engine.run(config)
        assertEquals(TerminalRunPhase.SUCCEEDED,result.receipt.phase)
        assertEquals("verified local task",File(root,"observed.txt").readText())
        File(root,"observed.txt").delete()
        File(root,"Makefile").appendText("\n# changed\n")
        assertTrue(runCatching{engine.run(config)}.isFailure)
        assertFalse(File(root,"observed.txt").exists())
    }
    @Test fun nestedExplicitDirectoryAndAmbiguousGradleAreConservative()=fixture{root->
        val child=File(root,"client").apply{mkdir()}
        File(child,"package.json").writeText("""{"scripts":{"test":"echo ok"}}""")
        File(child,"build.gradle").writeText("task build {}")
        File(child,"build.gradle.kts").writeText("tasks.register(\"build\") {}")
        val report=discoverTerminalProjectTasks(root,"client")
        val task=report.tasks.single()
        assertEquals("client/package.json",task.origin.path)
        assertEquals("client",task.step.directory)
        assertTrue(report.notes.any{it.contains("Multiple Gradle")})
        assertTrue(discoverTerminalProjectTasks(root).tasks.isEmpty())
    }
    @Test fun wrapperDiscoveryRequiresConnectedProfileEvenWithOfflineFlag()=fixture{root->
        File(root,"build.gradle.kts").writeText("tasks.register(\"verifyLocal\") {}")
        File(root,"gradlew").writeText("#!/bin/sh\nexit 0\n")
        val tasks=discoverTerminalProjectTasks(root).tasks
        assertEquals(setOf("gradle","bash"),tasks.map{it.step.executable}.toSet())
        val installed=terminalDiscoveredRun(tasks.first{it.step.executable=="gradle"})
        val wrapper=terminalDiscoveredRun(tasks.first{it.step.executable=="bash"})
        assertFalse(installed.connected);assertTrue(wrapper.connected)
        assertTrue(wrapper.steps.single().arguments.contains("--offline"))
        assertTrue(runCatching{validateTerminalRunConfig(wrapper.copy(connected=false))}.isFailure)
        verifyTerminalTaskOrigin(wrapper,root)
        File(root,"gradlew").delete()
        assertTrue(runCatching{verifyTerminalTaskOrigin(wrapper,root)}.isFailure)
    }
    private fun fixture(block:(File)->Unit){
        val root=Files.createTempDirectory("terminal-discovery").toFile().canonicalFile
        try{block(root)}finally{root.deleteRecursively()}
    }
}
