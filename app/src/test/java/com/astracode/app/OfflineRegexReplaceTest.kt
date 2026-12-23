package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class OfflineRegexReplaceTest {
    @Test fun capturesAndNoChangePreserveExactContent() {
        val input="cat 12\ncat 34\n"
        val result=OfflineRegexReplace.replace(input,"cat ([0-9]+)","dog $1")
        assertEquals("dog 12\ndog 34\n",result.output)
        assertEquals(2,result.matches)
        assertEquals(input,OfflineRegexReplace.replace(input,"unknown","x").output)
    }
    @Test fun refusesCatastrophicPatternAndLimits() {
        assertTrue(runCatching{OfflineRegexReplace.replace("a".repeat(14000)+"!", "(a+)+$", "x")}.isFailure)
        assertTrue(runCatching{OfflineRegexReplace.replace("a".repeat(10001),"a","b")}.isFailure)
        assertTrue(runCatching{OfflineRegexReplace.replace("x","(","b")}.isFailure)
    }
}
