package com.astracode.app

import com.astracode.terminal.TerminalCommandRunner
import com.astracode.terminal.TerminalOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class QuickRunHelpersTest{
    @Test fun literalCdKeepsOnlySafeStandaloneWorkingDirectoryChanges(){
        val root=Files.createTempDirectory("astra-quick-cd").toFile().canonicalFile
        val outside=Files.createTempDirectory("astra-quick-outside").toFile().canonicalFile
        try{
            val src=File(root,"src").apply{mkdirs()}
            val spaced=File(root,"folder && space").apply{mkdirs()}
            val optionFolder=File(root,"-folder").apply{mkdirs()}
            assertEquals(root,resolvePersistentQuickCd(root,src,parsePersistentQuickCd("cd")!!))
            assertEquals(root,resolvePersistentQuickCd(root,src,parsePersistentQuickCd("cd ..")!!))
            assertEquals(src,resolvePersistentQuickCd(root,root,parsePersistentQuickCd("cd ~/src")!!))
            assertEquals(spaced,resolvePersistentQuickCd(root,root,parsePersistentQuickCd("cd 'folder && space'")!!))
            assertEquals(optionFolder,resolvePersistentQuickCd(root,root,parsePersistentQuickCd("cd -- -folder")!!))
            assertNull(resolvePersistentQuickCd(root,root,parsePersistentQuickCd("cd ..")!!))
            Files.createSymbolicLink(File(root,"outside").toPath(),outside.toPath())
            assertNull(resolvePersistentQuickCd(root,root,parsePersistentQuickCd("cd outside")!!))
            for(command in listOf("cd src && pwd","cd src; pwd","cd src | cat","cd src\nprintf x","cd \"\$PROJECT/src\"","cd -","cd \\foo","cd src extra")){
                assertNull(command,parsePersistentQuickCd(command))
            }
            // The actual one-shot process runs compound cd normally. Its
            // directory change does not alter the next reviewed command's cwd.
            val runner=TerminalCommandRunner(root,shellOverride="/bin/sh")
            val compound=runner.execute("cd src && pwd",root)
            assertTrue(compound.standardError,compound.succeeded)
            assertEquals(src.absolutePath,compound.standardOutput.trim())
            val independent=runner.execute("pwd",root)
            assertEquals(root.absolutePath,independent.standardOutput.trim())
        }finally{root.deleteRecursively();outside.deleteRecursively()}
    }

    @Test fun boundedLiveBufferDrainsExactlyOnceAndClosesBeforeLateCallbacks(){
        val live=QuickRunOutputBuffer(8)
        live.append(TerminalOutputStream.STDOUT,"first")
        assertEquals("first",live.drain())
        live.append(TerminalOutputStream.STDERR,"err")
        live.append(TerminalOutputStream.STDOUT,"-last")
        assertEquals("err-last",live.drain())
        val receipt=live.finish()
        assertEquals("",receipt.text)
        assertEquals(10L,receipt.stdoutChars)
        assertEquals(3L,receipt.stderrChars)
        assertFalse(receipt.trimmed)
        live.append(TerminalOutputStream.STDOUT,"late")
        assertEquals("",live.drain())
        assertEquals(10L,live.finish().stdoutChars)
        val burst=QuickRunOutputBuffer(6)
        burst.append(TerminalOutputStream.STDOUT,"0123456789")
        burst.append(TerminalOutputStream.STDERR,"XY")
        val tail=burst.finish()
        assertEquals("6789XY",tail.text)
        assertTrue(tail.trimmed)
        assertEquals(10L,tail.stdoutChars)
        assertEquals(2L,tail.stderrChars)
    }

    @Test fun utf16ConsoleAndRetentionCapsNeverSplitSupplementaryCharacters(){
        assertEquals("a", "a😀z".terminalTextHead(2))
        assertEquals("z", "a😀z".terminalTextTail(2))
        assertEquals("😀z", "a😀z".terminalTextTail(3))
        assertEquals("", "😀".terminalTextTail(1))
        assertEquals("", "😀".terminalTextHead(1))
        // A single large callback may itself be larger than the display window.
        val single=QuickRunOutputBuffer(2)
        single.append(TerminalOutputStream.STDOUT,"😀z")
        val singleReceipt=single.finish()
        assertEquals("z",singleReceipt.text)
        assertTrue(singleReceipt.trimmed)
        assertEquals(3L,singleReceipt.stdoutChars)
        // A trim caused by another stream must not leave the low unit of an
        // earlier complete character at the beginning of the visible console.
        val across=QuickRunOutputBuffer(4)
        across.append(TerminalOutputStream.STDOUT,"😀a")
        across.append(TerminalOutputStream.STDERR,"bc")
        val receipt=across.finish()
        assertEquals("abc",receipt.text)
        assertTrue(receipt.trimmed)
        assertEquals(3L,receipt.stdoutChars)
        assertEquals(2L,receipt.stderrChars)
        assertEquals(receipt.text,receipt.text.encodeToByteArray(throwOnInvalidSequence=true).decodeToString())
    }
}
