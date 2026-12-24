package com.astracode.app

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AdvancedWorkstationCoreTest {
    @Test fun blocksUseBoundedConditionAndRepeatAndEscapeLiteralSource() {
        val blocks=listOf(VisualBlock(VisualBlockKind.IF_EMPTY,"A"),VisualBlock(VisualBlockKind.APPEND,"\"\n😀"),VisualBlock(VisualBlockKind.REPEAT,repeat=2))
        assertEquals("A\"\n😀A\"\n😀",evaluateVisualBlocks(blocks))
        assertEquals(blocks,decodeVisualBlocks(encodeVisualBlocks(blocks)))
        assertFalse(runCatching{decodeVisualBlocks("[{\"kind\":\"TEXT\",\"text\":\"A\",\"repeat\":1,\"other\":true}]")}.isSuccess)
        val code=visualBlocksPython(blocks)
        assertTrue(code.contains("if not value:"))
        assertTrue(code.contains("value *= 2"))
        assertTrue(code.contains("\\\"\\n😀"))
        assertFalse(runCatching { evaluateVisualBlocks(listOf(VisualBlock(VisualBlockKind.REPEAT,repeat=13))) }.isSuccess)
        assertFalse(runCatching { evaluateVisualBlocks(listOf(VisualBlock(VisualBlockKind.TEXT,"x".repeat(512)),VisualBlock(VisualBlockKind.REPEAT,repeat=12),VisualBlock(VisualBlockKind.REPEAT,repeat=2))) }.isSuccess)
        assertFalse(runCatching { visualBlocksPython(listOf(VisualBlock(VisualBlockKind.TEXT,"\uD800"))) }.isSuccess)
    }
    @Test fun filesystemBenchmarkVerifiesBytesAndRemovesProbe() = runBlocking {
        val cache=Files.createTempDirectory("astra-bench-test").toFile()
        try{
            val result=runWorkstationBenchmark(cache,20,{30},65536)
            assertEquals(65536,result.bytes)
            assertTrue(result.writeNanos>0 && result.readNanos>0 && result.digestNanos>0)
            assertTrue(result.mibSecond(result.readNanos)>0)
            assertTrue(cache.listFiles()!!.isEmpty())
        }finally{cache.deleteRecursively()}
    }
}
