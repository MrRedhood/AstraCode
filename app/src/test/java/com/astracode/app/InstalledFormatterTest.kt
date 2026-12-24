package com.astracode.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class InstalledFormatterTest{
    @Test fun fixedToolAndExactPathCannotInjectArguments(){
        val sha="a".repeat(64)
        val sh=InstalledFormatter("shfmt","scripts/fixture.sh",sha)
        val input=File("/private temporary/source.sh")
        assertEquals(listOf("-i","2","-ln","bash",input.absolutePath),sh.argv(input))
        assertEquals(sh,InstalledFormatter.decode(sh.encode()))
        val go=InstalledFormatter("gofmt","main.go",sha)
        assertEquals(listOf(input.absolutePath),go.argv(input))
        assertTrue(runCatching{InstalledFormatter("sh","main.sh",sha).encode()}.isFailure)
        assertTrue(runCatching{InstalledFormatter("gofmt","../main.go",sha).encode()}.isFailure)
        assertTrue(runCatching{InstalledFormatter("gofmt","main.sh",sha).encode()}.isFailure)
        assertTrue(runCatching{InstalledFormatter("shfmt","main.sh","wrong").encode()}.isFailure)
        assertTrue(runCatching{InstalledFormatter.decode(sh.encode()+("argv" to "--unsafe"))}.isFailure)
    }

    @Test fun actualInstalledGoFormatterUsesExactFixedArgv(){
        val binary=System.getenv("PATH").orEmpty().split(java.io.File.pathSeparator).map{java.io.File(it,"gofmt")}.firstOrNull{it.isFile&&it.canExecute()}
            ?:error("gofmt host fixture requires installed Go formatter")
        val root=java.nio.file.Files.createTempDirectory("astra-gofmt-fixture").toFile()
        try{
            val file=java.io.File(root,"source.go")
            val raw="package demo\nfunc f()int{return 1}\n"
            file.writeText(raw)
            val config=InstalledFormatter("gofmt","source.go","a".repeat(64))
            val process=ProcessBuilder(listOf(binary.absolutePath)+config.argv(file)).directory(root).start()
            val result=process.inputStream.bufferedReader().use{it.readText()}
            assertTrue(process.waitFor(5,java.util.concurrent.TimeUnit.SECONDS));assertEquals(0,process.exitValue())
            assertTrue(result.contains("func f() int { return 1 }"));assertNotEquals(raw,result);assertEquals(raw,file.readText())
        }finally{root.deleteRecursively()}
    }
}
