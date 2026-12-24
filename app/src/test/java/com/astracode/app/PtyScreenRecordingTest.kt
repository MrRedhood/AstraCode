package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class PtyScreenRecordingTest{
    @Test fun explicitSelectionRedactionAndRoundTrip(){
        val raw="first actual output\npassword=\u001b[31mexample-secret\u001b[0m\nlast actual output"
        val lines=reviewedPtyLines(raw)
        assertEquals("first actual output",lines.first())
        assertFalse(lines.joinToString().contains("example-secret"))
        val runId=java.util.UUID.randomUUID().toString()
        val capture=PtyScreenCapture(runId,"Tests",100L,lines)
        assertTrue(runCatching{saveReviewedPtyCapture(capture,emptySet())}.isFailure)
        val saved=saveReviewedPtyCapture(capture,setOf(0,2))
        assertEquals("first actual output\nlast actual output",saved.output)
        assertEquals(runId,saved.runId)
        val encoded=encodePtyCaptures(listOf(saved))
        assertEquals(listOf(saved),decodePtyCaptures(encoded))
        assertTrue(runCatching{decodePtyCaptures(encoded.replace("\"at\":100","\"at\":\"100\""))}.isFailure)
        assertTrue(runCatching{decodePtyCaptures(encoded.replace("last actual output","password=not-for-storage"))}.isFailure)
    }
}
