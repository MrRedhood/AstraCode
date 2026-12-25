package com.astracode.app

import com.astracode.terminal.TerminalCommandRunner
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TerminalRunConfigTest {
    @Test fun configRoundTripLiteralArgvAndConservativeConnectedClassification(){
        val config=TerminalRunConfig(newTerminalRunId(),"Build check",false,listOf(
            TerminalRunStep("Inspect","printf",listOf("%s","x'; touch sentinel",""),"",30),
            TerminalRunStep("Gradle","gradle",listOf("assembleDebug","--offline"),"app",600)))
        assertEquals(listOf(config),decodeTerminalRunConfigs(encodeTerminalRunConfigs(listOf(config))))
        assertEquals("'printf' '%s' 'x'\\''; touch sentinel' ''",terminalRunCommand(config.steps.first()))
        assertFalse(terminalStepNeedsNetwork(config.steps.last()))
        assertTrue(terminalStepNeedsNetwork(TerminalRunStep("Download","curl",listOf("https://example.invalid"))))
        assertTrue(terminalStepNeedsNetwork(TerminalRunStep("Gradle","bash",listOf("./gradlew","assembleDebug"))))
        assertTrue(terminalStepNeedsNetwork(TerminalRunStep("Offline wrapper","bash",listOf("./gradlew","assembleDebug","--offline"))))
        assertTrue(terminalStepNeedsNetwork(TerminalRunStep("Wrapper","gradlew",listOf("--offline","test"))))
        assertTrue(terminalStepNeedsNetwork(TerminalRunStep("Shell wrapper","sh",listOf("-c","./tools/gradlew --offline test"))))
        assertTrue(terminalStepNeedsNetwork(TerminalRunStep("Go get","go",listOf("get","example.invalid/pkg"))))
        val old=config.copy(steps=listOf(TerminalRunStep("Legacy wrapper","bash",listOf("./gradlew","--offline","test"))))
        assertEquals(old,decodeTerminalRunConfigs(encodeTerminalRunConfigs(listOf(old))).single()) // legacy remains readable, not authorized
        assertTrue(runCatching{validateTerminalRunConfig(old)}.isFailure)
        validateTerminalRunConfig(old.copy(connected=true))
        assertTrue(runCatching{validateTerminalRunConfig(config.copy(steps=listOf(TerminalRunStep("Fetch","git",listOf("fetch")))))}.isFailure)
        validateTerminalRunConfig(config.copy(connected=true,steps=listOf(TerminalRunStep("Fetch","git",listOf("fetch")))))
        assertTrue(runCatching{terminalRunCommand(TerminalRunStep("Secret","git",listOf("--token", "abc")))}.isFailure)
        assertTrue(runCatching{validateTerminalRunConfig(config.copy(steps=listOf(config.steps[0].copy(directory="../other"))))}.isFailure)
        assertTrue(runCatching{validateTerminalRunConfig(config.copy(steps=List(6){config.steps[1].copy(timeoutSeconds=900)}))}.isFailure)
    }

    @Test fun connectedPackageResolutionCannotBorrowOfflineFlagsOrOverrideThem(){
        fun step(program:String,vararg args:String)=TerminalRunStep("Resolve",program,args.toList())
        val supported=listOf(
            step("npm","ci","--offline"),
            step("npm","--offline","install","demo"),
            step("npm","i","--offline","demo"),
            step("pkg","list-all"),
            step("yarn","--version"),
            step("pip","install","--no-index","demo"),
            step("pip3.12","install","--no-index","demo"),
            step("python3","-m","pip","install","demo","--no-index"),
            step("gradle","--offline","assembleDebug")
        )
        val connected=listOf(
            step("npm","install","--no-index"), // npm config get offline --no-index => false
            step("pip","install","--offline","demo"),
            step("pip3.12","install","--offline","demo"),
            step("npm","install","--offline","--offline=false"),
            step("npm","install","--offline","false"),
            step("npm","install","--offline","--no-offline"),
            step("npm","install","--offline","--off=false"),
            step("npm","install","--offline","--no-of"),
            step("npm","install","--OFFLINE"),
            step("npm","install","--","--offline"),
            step("npm","install","--offline=false","--no-index"),
            step("npm","install","--offline","https://example.invalid/pkg.tgz"),
            step("npm","install","--offline","github:example/demo"),
            step("npm","install","--offline","example/demo"),
            step("pip","install","--no-index","demo @ https://example.invalid/pkg.whl"),
            step("pip","install","--no-index","git+ssh://git@example.invalid/demo"),
            step("pip","install","--","--no-index"),
            step("pnpm","install","--no-index"),
            step("apt","install","--offline","demo"),
            step("npm","i","demo"),
            step("npm","i","demo","--no-index"),
            step("pkg","reinstall","python"),
            step("apt","reinstall","git"),
            step("apt-get","dist-upgrade"),
            step("apt","full-upgrade"),
            step("apt-get","source","python"),
            step("yarn"),
            step("yarn","--silent"),
            step("go","mod","tidy"),
            step("go","mod","download","--offline"),
            step("go","mod","vendor"),
            step("gradle","assembleDebug","--","--offline"),
            step("gradle","assembleDebug","--offline","--offline=false")
        )
        supported.forEach{assertFalse(it.toString(),terminalStepNeedsNetwork(it))}
        connected.forEach{
            assertTrue(it.toString(),terminalStepNeedsNetwork(it))
            val profile=TerminalRunConfig(newTerminalRunId(),"Review",false,listOf(it))
            assertTrue(runCatching{validateTerminalRunConfig(profile)}.isFailure)
        }
    }

    @Test fun actualRunUsesLiteralArgvStopsOnFailedStepAndStoresOnlyMetadata()=fixture{root, runner->
        File(root,"src").mkdir()
        File(root,"src/Main.kt").writeText("fun demo() = Unit\n")
        val config=TerminalRunConfig(newTerminalRunId(),"Actual sequence",false,listOf(
            TerminalRunStep("Literal","printf",listOf("%s","hello; touch injected"),"",30),
            TerminalRunStep("Failed test","sh",listOf("-c","printf '%s\\n' 'src/Main.kt:3: error: example' >&2; exit 7"),"",30),
            TerminalRunStep("Never run","touch",listOf("must-not-exist"),"",30)))
        val receipts=mutableListOf<TerminalRunReceipt>()
        val observed=mutableListOf<TerminalRunProgress>()
        val engine=TerminalTaskRunner(root,{true}){step,command,cwd,line->
            runner.execute(command,cwd,timeoutMillis=step.timeoutSeconds*1000L,onOutputLine=line)
        }
        val result=engine.run(config,{receipts+=it},{synchronized(observed){observed+=it}})
        assertEquals(TerminalRunPhase.FAILED,result.receipt.phase)
        assertEquals(listOf(TerminalRunPhase.SUCCEEDED,TerminalRunPhase.FAILED,TerminalRunPhase.SKIPPED),result.receipt.steps.map{it.phase})
        assertEquals(listOf(0,7,null),result.receipt.steps.map{it.exit})
        assertTrue(result.outputs.first().text.contains("hello; touch injected"))
        assertEquals(listOf(TerminalFileLink("src/Main.kt",3)),result.outputs.last().links)
        val compilerOutput=File(root,"src/Main.kt").absolutePath+":3:1: error: example\n/outside/Other.kt:2:1: error: private\nsrc/Missing.kt:1:1: error: absent"
        assertEquals(listOf(TerminalFileLink("src/Main.kt",3)),terminalRunSourceLinks(root,root,compilerOutput,""))
        assertFalse(File(root,"injected").exists())
        assertFalse(File(root,"must-not-exist").exists())
        assertTrue(receipts.any{it.phase==TerminalRunPhase.RUNNING&&it.steps[1].phase==TerminalRunPhase.RUNNING})
        val encoded=encodeTerminalRunReceipts(listOf(receipts.last()))
        assertEquals(listOf(result.receipt),decodeTerminalRunReceipts(encoded))
        assertFalse(encoded.contains("hello; touch injected"))
        assertFalse(encoded.contains("src/Main.kt"))
        assertFalse(encoded.contains("error: example"))
    }

    @Test fun actualInterruptCancelsStepAndNeverReplaysRemainingSequence()=fixture{root,runner->
        val config=TerminalRunConfig(newTerminalRunId(),"Cancel sequence",false,listOf(
            TerminalRunStep("Wait","sh",listOf("-c","printf started > started-marker; (sleep 1; printf orphan > orphan-marker) & wait"),"",30),
            TerminalRunStep("Never run","touch",listOf("must-not-exist"),"",30)))
        val receipts=java.util.Collections.synchronizedList(mutableListOf<TerminalRunReceipt>())
        val interrupted=java.util.concurrent.atomic.AtomicBoolean(false)
        val engine=TerminalTaskRunner(root,{true}){step,command,cwd,line->
            runner.execute(command,cwd,timeoutMillis=step.timeoutSeconds*1000L,onOutputLine=line)
        }
        val worker=Thread{try{engine.run(config,{receipts+=it})}catch(cancel:InterruptedException){interrupted.set(true)}}
        worker.start()
        try{
            val deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4)
            while(!File(root,"started-marker").isFile&&System.nanoTime()<deadline)Thread.sleep(10)
            assertTrue(File(root,"started-marker").isFile)
            worker.interrupt()
            worker.join(5000)
            assertFalse(worker.isAlive)
            assertTrue(interrupted.get())
            assertEquals(TerminalRunPhase.CANCELLED,receipts.last().phase)
            assertEquals(listOf(TerminalRunPhase.CANCELLED,TerminalRunPhase.SKIPPED),receipts.last().steps.map{it.phase})
            Thread.sleep(1200)
            assertFalse(File(root,"orphan-marker").exists())
            assertFalse(File(root,"must-not-exist").exists())
        }finally{if(worker.isAlive){worker.interrupt();worker.join(5000)}}
    }

    @Test fun preflightAndInterruptedMetadataRecoveryDoNotExecute(){
        val root=Files.createTempDirectory("terminal-run-preflight").toFile().canonicalFile
        val outside=Files.createTempDirectory("terminal-run-outside").toFile().canonicalFile
        try{
            val config=TerminalRunConfig(newTerminalRunId(),"Recovered sequence",false,listOf(
                TerminalRunStep("OK","printf",listOf("fixture"),"",30),
                TerminalRunStep("Missing","missingtool",emptyList(),"missing",30),
                TerminalRunStep("Symlink","printf",listOf("fixture"),"link",30)))
            Files.createSymbolicLink(File(root,"link").toPath(),outside.toPath())
            val status=terminalRunPreflight(config,root){it=="printf"}
            assertEquals(listOf(true,false,false),status.map{it.ready})
            val receipt=TerminalRunReceipt(newTerminalRunId(),config.id,config.name,1000,400,TerminalRunPhase.RUNNING,listOf(
                TerminalRunStepReceipt("OK",TerminalRunPhase.SUCCEEDED,0,400),
                TerminalRunStepReceipt("Missing",TerminalRunPhase.RUNNING),
                TerminalRunStepReceipt("Symlink")))
            val recovered=terminalInterruptedReceipt(decodeTerminalRunReceipts(encodeTerminalRunReceipts(listOf(receipt))).single())
            assertEquals(TerminalRunPhase.INTERRUPTED,recovered.phase)
            assertEquals(listOf(TerminalRunPhase.SUCCEEDED,TerminalRunPhase.INTERRUPTED,TerminalRunPhase.SKIPPED),recovered.steps.map{it.phase})
            assertEquals(400L,recovered.elapsedMillis)
        }finally{Files.deleteIfExists(File(root,"link").toPath());root.deleteRecursively();outside.deleteRecursively()}
    }

    private fun fixture(block:(File,TerminalCommandRunner)->Unit){
        Assume.assumeTrue(File("/bin/sh").canExecute()&&File("/usr/bin/setsid").canExecute())
        val root=Files.createTempDirectory("terminal-runs-fixture").toFile().canonicalFile
        try{block(root,TerminalCommandRunner(root,shellOverride="/bin/sh",maxOutputCharacters=32000,maximumTimeoutMillis=900000L))}
        finally{root.deleteRecursively()}
    }
}
