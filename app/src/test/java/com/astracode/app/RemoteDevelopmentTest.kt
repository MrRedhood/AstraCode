package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RemoteDevelopmentTest{
    private val target=RemoteDevTarget("fixture@example.org","workspace")
    private fun exec(home:File,script:String,input:ByteArray=byteArrayOf()):Pair<Int,String>{
        val process=ProcessBuilder("sh","-c",script).redirectErrorStream(true).apply{
            environment()["HOME"]=home.absolutePath;environment()["SHELL"]="/bin/sh";environment()["TMUX_TMPDIR"]=home.absolutePath
        }.start()
        process.outputStream.use{it.write(input)}
        assertTrue(process.waitFor(10,TimeUnit.SECONDS))
        return process.exitValue() to process.inputStream.bufferedReader().readText()
    }
    @Test fun realLocalShellExercisesRemoteWorkspaceReadWriteAndStaleConflict(){
        val home=Files.createTempDirectory("astra-remote-fixture").toFile().canonicalFile
        val source=Files.createTempDirectory("astra-remote-source").toFile().canonicalFile
        try{
            File(source,"Main.kt").writeText("val a=1\n")
            val archive=ProcessBuilder("tar","-cf","-","-C",source.absolutePath,".").start()
            val bytes=archive.inputStream.readBytes();assertEquals(0,archive.waitFor())
            val create=exec(home,remoteWorkspaceCreate(target),bytes)
            assertEquals(create.second,0,create.first);assertTrue(create.second.contains("ASTRA_WORKSPACE_READY"))
            assertNotEquals(0,exec(home,remoteWorkspaceCreate(target),bytes).first)
            val read=exec(home,remoteSourceRead(target,"Main.kt"));assertEquals(read.second,0,read.first)
            val receipt=decodeRemoteSource("Main.kt",read.second);assertEquals("val a=1\n",receipt.text)
            val next="val a=2\n";val digest=cacheDigest(next.byteInputStream())
            val saved=exec(home,remoteSourceWrite(target,receipt,digest),next.toByteArray())
            assertEquals(saved.second,0,saved.first);assertTrue(saved.second.contains("ASTRA_SOURCE_SAVED "+digest))
            assertNotEquals(0,exec(home,remoteSourceWrite(target,receipt,digest),next.toByteArray()).first)
            val readAfter=exec(home,remoteSourceRead(target,"Main.kt"));assertEquals(next,decodeRemoteSource("Main.kt",readAfter.second).text)
            val work=File(home,".astracode-workspaces/workspace")
            Files.createSymbolicLink(File(work,"Link.kt").toPath(),File(source,"Main.kt").toPath())
            assertNotEquals(0,exec(home,remoteSourceRead(target,"Link.kt")).first)
            assertTrue(target.ssh("true").contains("StrictHostKeyChecking=yes"))
            assertTrue(runCatching{RemoteDevTarget("-oProxyCommand=bad","x")}.isFailure)
            assertTrue(runCatching{remoteDevPath("../secret.kt")}.isFailure)
        }finally{eraseCanvasPreview(home);eraseCanvasPreview(source)}
    }
    @Test fun persistentTmuxSessionReconnectsAndReceivesExactLineWhenInstalled(){
        assumeTrue("Host has no tmux runtime",ProcessBuilder("sh","-c","command -v tmux").start().waitFor()==0)
        val home=Files.createTempDirectory("astra-remote-tmux").toFile().canonicalFile
        try{
            val work=File(home,".astracode-workspaces/workspace").apply{mkdirs()}
            File(work,".astra-ready").writeText("")
            val started=exec(home,remoteSessionStart(target));assertEquals(started.second,0,started.first)
            assertTrue(started.second.contains("ASTRA_SESSION_READY new"))
            val sent=exec(home,remoteSessionSend(target,"echo ASTRA_TMUX_FIXTURE"));assertEquals(sent.second,0,sent.first)
            var actual=""
            for(i in 0..30){actual=exec(home,remoteSessionCapture(target)).second;if(actual.lineSequence().any{it.trim()=="ASTRA_TMUX_FIXTURE"})break;Thread.sleep(100)}
            assertTrue(actual,actual.lineSequence().any{it.trim()=="ASTRA_TMUX_FIXTURE"})
            val reconnect=exec(home,remoteSessionStart(target));assertEquals(reconnect.second,0,reconnect.first)
            assertTrue(reconnect.second.contains("ASTRA_SESSION_READY existing"))
            assertTrue(exec(home,remoteSessionCapture(target)).second.lineSequence().any{it.trim()=="ASTRA_TMUX_FIXTURE"})
            val second=exec(home,remoteSessionSend(target,"echo ASTRA_TMUX_RECONNECTED"));assertEquals(second.second,0,second.first)
            for(i in 0..30){actual=exec(home,remoteSessionCapture(target)).second;if(actual.lineSequence().any{it.trim()=="ASTRA_TMUX_RECONNECTED"})break;Thread.sleep(100)}
            assertTrue(actual,actual.lineSequence().any{it.trim()=="ASTRA_TMUX_RECONNECTED"})
            assertTrue(actual,actual.lineSequence().any{it.trim()=="ASTRA_TMUX_FIXTURE"})
            assertEquals(0,exec(home,remoteSessionStop(target)).first)
            assertNotEquals(0,exec(home,remoteSessionCapture(target)).first)
        }finally{runCatching{exec(home,remoteSessionStop(target))};eraseCanvasPreview(home)}
    }
}
