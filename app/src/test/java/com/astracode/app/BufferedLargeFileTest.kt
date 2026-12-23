package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
class BufferedLargeFileTest{
    @Test fun pagesAreBoundedAndUtf8BoundariesAndMutationAreChecked(){
        val root=Files.createTempDirectory("large-buffer").toFile()
        try{
            val file=java.io.File(root,"big.log")
            val text="a".repeat(BufferedLargeFile.PAGE_BYTES-1)+"😀"+"b".repeat(1000)
            file.writeText(text)
            val first=BufferedLargeFile.page(root,"big.log",0)
            assertEquals(BufferedLargeFile.PAGE_BYTES.toLong()-1,first.end)
            assertFalse(first.repaired)
            val second=BufferedLargeFile.page(root,"big.log",first.end,first.identity)
            assertEquals(text,first.text+second.text)
            file.appendText("changed")
            assertTrue(runCatching{BufferedLargeFile.page(root,"big.log",0,first.identity)}.isFailure)
            assertTrue(runCatching{BufferedLargeFile.page(root,"../big.log",0)}.isFailure)
        }finally{root.deleteRecursively()}
    }
}
