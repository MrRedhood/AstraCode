package com.astracode.app

import com.astracode.terminal.TerminalCommandResult
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class TerminalRetentionSecurityTest{
    @Test fun ansiDisguisedSecretsAndCredentialCommandsNeverRecord(){
        val root=File(System.getProperty("java.io.tmpdir"))
        val raw="pass\u001b[31mword\u001b[0m=example-secret"
        assertTrue(terminalRetentionSensitive("echo sample",raw))
        assertTrue(terminalRetentionSensitive("cat .env","UNRECOGNIZED=abc"))
        assertTrue(terminalRetentionSensitive("printenv","HOME=/tmp"))
        val result=TerminalCommandResult("cat .env",root.path,0,raw,"",false,false,1)
        val block=localCommandBlock(result,true,root)
        assertFalse(block.recorded)
        assertFalse(block.output.contains("example-secret"))
        assertFalse(block.command.contains(".env"))
        val book=TerminalRecordBook().apply{add(block)}
        assertThrows(IllegalArgumentException::class.java){book.export()}
    }
    @Test fun strictReplayTypesAndSensitiveImportedText(){
        val ordinary="""{"schema":1,"outputOnly":true,"blocks":[{"output":"hello","exit":0,"millis":1,"timeout":false,"truncated":false}]}"""
        assertEquals("hello",decodeTerminalOutputReplay(ordinary).single().output)
        assertTrue(runCatching{decodeTerminalOutputReplay(ordinary.replace("\"exit\":0","\"exit\":\"0\""))}.isFailure)
        assertTrue(runCatching{decodeTerminalOutputReplay(ordinary.replace("\"millis\":1","\"millis\":1.5"))}.isFailure)
        val hidden=decodeTerminalOutputReplay(ordinary.replace("hello","password=example-secret")).single()
        assertFalse(hidden.output.contains("example-secret"))
    }
}
