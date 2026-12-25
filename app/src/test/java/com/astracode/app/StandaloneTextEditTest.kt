package com.astracode.app

import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import org.junit.Assert.*
import org.junit.Test

class StandaloneTextEditTest {
    // Independent equivalent of the writer's U+FFFD normalization.
    private fun encodedLength(text:String):Long =
        Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .replaceWith("\uFFFD".toByteArray(Charsets.UTF_8))
            .encode(CharBuffer.wrap(text)).remaining().toLong()

    @Test fun standalonePasteAndReplacingAreCheckedBeforeAllocationAtByteBoundary(){
        assertEquals(8L*1024*1024,MAX_STANDALONE_DOCUMENT_BYTES)
        assertTrue(standaloneTextFits("abc",3))
        assertFalse(standaloneTextFits("abc",2))
        assertTrue(standaloneTextFits("é中😀",9))
        assertFalse(standaloneTextFits("é中😀",8))
        val old="ab中"
        assertNull(standaloneEditWithinLimit(old,1,1,"😀",8))
        assertEquals("ab中",old)
        assertEquals("ab😀",standaloneEditWithinLimit(old,2,3,"😀",6))
        assertNull(standaloneEditWithinLimit(old,2,3,"😀",5))
        assertEquals("ab",standaloneEditWithinLimit(old,2,3,"",2))
        assertNull(standaloneEditWithinLimit(old,-1,1,"",10))
        assertNull(standaloneEditWithinLimit(old,2,1,"",10))
        assertNull(standaloneEditWithinLimit(old,0,8,"",10))
    }

    @Test fun normalizationAndSurrogatePairsAcrossEditSegmentsMatchActualUtf8(){
        val high="\uD83D"
        val low="\uDE00"
        assertFalse(standaloneTextFits(high,2))
        assertTrue(standaloneTextFits(low,3))
        assertEquals("😀",standaloneEditWithinLimit(high,1,1,low,4))
        assertNull(standaloneEditWithinLimit(high,1,1,low,3))
        val before=high+"x"+low
        assertEquals("😀",standaloneEditWithinLimit(before,1,2,"",4))
        assertNull(standaloneEditWithinLimit("😀",1,1,"x",6))
        assertEquals(high+"x"+low,standaloneEditWithinLimit("😀",1,1,"x",7))
    }

    @Test fun exactProjectedByteLimitMatchesUtf8EncoderForEverySmallEdit(){
        val samples=listOf("","abc","é","中","😀","\uD83D","\uDE00","a\uD83D\uDE00z","\uD83Dx\uDE00")
        for(source in samples)for(start in 0..source.length)for(end in start..source.length)for(replacement in samples){
            val expected=source.replaceRange(start,end,replacement)
            val size=encodedLength(expected)
            assertTrue(standaloneEditFits(source,start,end,replacement,size))
            assertEquals(expected,standaloneEditWithinLimit(source,start,end,replacement,size))
            if(size>0)assertFalse(standaloneEditFits(source,start,end,replacement,size-1))
        }
    }
}
