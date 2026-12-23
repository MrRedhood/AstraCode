package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import com.astracode.terminal.TerminalCommandResult
import java.io.File

class TerminalExperienceTest{
    @Test fun createsStructuredEvidenceAndExportsOutputNeverCommands(){
        val root=File(System.getProperty("java.io.tmpdir"))
        val result=TerminalCommandResult("echo safe",root.path,7,"src/Main.kt:15","stderr",false,false,120)
        val book=TerminalRecordBook()
        book.add(localCommandBlock(result,false,root));book.add(localCommandBlock(result,true,root))
        assertEquals("Exit 7",book.blocks.first().summary)
        val raw=book.export()
        assertFalse(raw.contains("echo safe"));assertFalse(raw.contains("workingDirectory"))
        val saved=decodeTerminalOutputReplay(raw).single()
        assertEquals(120L,saved.millis);assertEquals(7,saved.exit)
        assertTrue(saved.output.contains("src/Main.kt:15"))
        assertThrows(IllegalArgumentException::class.java){decodeTerminalOutputReplay(raw.replace("\"outputOnly\":true","\"command\":\"rm x\",\"outputOnly\":true"))}
    }
    @Test fun completionIsTextOnlyAndLinksRejectUntrustedPaths(){
        assertTrue(localTerminalCompletions("git st",emptyList()).contains("git status"))
        assertTrue(localTerminalCompletions("cat Ma",listOf("Main.kt")).contains("cat Main.kt"))
        assertTrue(localTerminalCompletions("cat x; rm",listOf("x")).isEmpty())
        val links=safeTerminalLinks("src/Main.kt:15\n../private.kt:2\n/etc/x.kt:5\n.env:1\nsrc/Main.kt:0")
        assertEquals(listOf(TerminalFileLink("src/Main.kt",15)),links)
        assertEquals(listOf(TerminalFileLink("src/Foo.kt",5)),safeTerminalLinks("Foo.kt:5","src"))
    }
}
