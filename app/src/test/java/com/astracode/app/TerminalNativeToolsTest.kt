package com.astracode.app

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class TerminalNativeToolsTest{
    private fun executable(path:File,body:String="#!/bin/sh\nexit 0\n"):File{
        path.parentFile!!.mkdirs()
        path.writeText(body)
        assertTrue(path.setExecutable(true))
        return path
    }
    private fun packageRoot(root:File):File=File(root,"native prefix").apply{
        executable(File(this,"bin/apt-get"))
        executable(File(this,"bin/bash"))
    }
    @Test fun nativeToolsAndSelectedJdkAreResolvedOnlyForCompatibleRoot(){
        val root=Files.createTempDirectory("astra-terminal-native").toFile().canonicalFile
        try{
            val core=File(root,"offline core")
            val home=File(root,"home").apply{mkdirs()}
            executable(File(core,"bin/bash"))
            executable(File(core,"bin/sh"))
            val grep=executable(File(core,"bin/grep"))
            val native=packageRoot(root)
            val zsh=executable(File(native,"bin/zsh"))
            val python=executable(File(native,"bin/python"))
            val java17=executable(File(native,"lib/jvm/java-17-openjdk/bin/javac"))
            val java21=executable(File(native,"lib/jvm/java-21-openjdk/bin/javac"))
            File(home,".astra-jdk").writeText("17\n")
            assertEquals(TerminalExecutable(grep,TerminalToolSource.BUNDLED),resolveTerminalExecutable(core,native,home,"grep"))
            assertEquals(TerminalExecutable(python,TerminalToolSource.DIRECT),resolveTerminalExecutable(core,native,home,"python"))
            assertEquals(TerminalExecutable(java17,TerminalToolSource.DIRECT),resolveTerminalExecutable(core,native,home,"javac"))
            assertEquals(TerminalExecutable(zsh,TerminalToolSource.DIRECT),resolveTerminalShell(core,native,home,TerminalShellProfile.ZSH))
            assertNull(resolveTerminalShell(core,null,home,TerminalShellProfile.ZSH))
            assertNull(resolveTerminalExecutable(core,null,home,"python"))
            val redirected=File(root,"redirected")
            Files.createSymbolicLink(redirected.toPath(),native.toPath())
            assertNull(resolveTerminalExecutable(core,redirected,home,"python"))
            Files.delete(redirected.toPath())
            File(home,".astra-jdk").delete()
            assertEquals(java21,resolveTerminalExecutable(core,native,home,"javac")!!.file)
            // Neither an interrupted bootstrap nor a symlink outside the direct root
            // is accepted as an installed native command.
            File(native,"bin/apt-get").delete()
            assertNull(resolveTerminalExecutable(core,native,home,"python"))
            executable(File(native,"bin/apt-get"))
            Files.createSymbolicLink(File(native,"bin/fish").toPath(),executable(File(root,"elsewhere/fish")).toPath())
            assertNull(resolveTerminalShell(core,native,home,TerminalShellProfile.FISH))
            assertThrows(IllegalArgumentException::class.java){resolveTerminalExecutable(core,native,home,"../python")}
        }finally{root.deleteRecursively()}
    }

    @Test fun alternateShellUsesInitializedBashAndExactArgvWithoutPathInterpolation(){
        val root=Files.createTempDirectory("astra shell spaces").toFile().canonicalFile
        try{
            val core=File(root,"core directory")
            File(core,"bin").mkdirs()
            Files.createSymbolicLink(File(core,"bin/bash").toPath(),File("/bin/bash").toPath())
            val home=File(root,"home").apply{mkdirs()}
            val native=packageRoot(root)
            val d='$'
            val script="""#!/bin/sh
printf '%s\n%s\n%s\n' "$d{ASTRA_BOOTSTRAPPED}" "$d{SHELL}" "$d*"
"""
            val zsh=executable(File(native,"bin/zsh"),script)
            val fish=executable(File(native,"bin/fish"),script)
            val init=File(core,"astracode.bash").apply{writeText("export ASTRA_BOOTSTRAPPED=ready\n")}
            for((profile,expected,flags)in listOf(
                Triple(TerminalShellProfile.ZSH,zsh,"-f -i"),
                Triple(TerminalShellProfile.FISH,fish,"--no-config -i")
            )){
                val launch=requireNotNull(terminalShellLaunch(core,native,home,init,profile))
                assertEquals(File(core,"bin/bash"),launch.program)
                assertEquals(expected,launch.selected.file)
                assertTrue(launch.arguments.contains(expected.absolutePath))
                assertFalse(launch.arguments[3].contains(expected.path))
                val process=ProcessBuilder(listOf(launch.program.path)+launch.arguments.drop(1))
                    .directory(root).redirectErrorStream(true).apply{
                        environment()["BASH_ENV"]=init.path
                        environment()["HOME"]=home.path
                    }.start()
                if(!process.waitFor(5,java.util.concurrent.TimeUnit.SECONDS)){
                    process.destroyForcibly();fail("Alternate shell fixture did not exit")
                }
                val output=process.inputStream.bufferedReader().use{it.readText()}
                assertEquals(output,0,process.exitValue())
                assertEquals(listOf("ready",expected.absolutePath,flags),output.trim().lines())
            }
        }finally{root.deleteRecursively()}
    }
}
