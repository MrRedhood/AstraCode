package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
class OfflineTestWatcherTest{
    @Test fun onlyChangedSourcesAreScheduled(){
        val old=OfflineTestBaseline.from(mapOf("app/src/A.kt" to "old","lib/src/B.kt" to "same","gone.py" to "old"))
        val next=OfflineTestBaseline.from(mapOf("app/src/A.kt" to "new","lib/src/B.kt" to "same","added.py" to "new"))
        assertEquals(setOf("app/src/A.kt","gone.py","added.py"),old.changed(next))
        assertEquals(emptySet<String>(),next.changed(next))
        assertEquals(old,OfflineTestBaseline.decode(old.hashes))
        assertTrue(runCatching{OfflineTestBaseline.decode(mapOf("A.kt" to "broken"))}.isFailure)
    }
    @Test fun exactScopePreservesMultilinePinnedGradleCommands(){
        val scripts=listOf(cachedOfflineGradleCommand("8.14.3",":app:testDebugUnitTest"),cachedOfflineGradleCommand("8.14.3",":lib:testDebugUnitTest"))
        assertEquals(scripts,decodeOfflineTestScope(encodeOfflineTestScope(scripts)))
        assertTrue(scripts.none{it.contains("sh gradlew")})
        assertTrue(runCatching{decodeOfflineTestScope("old\nplain\ncommand")}.isFailure)
    }
    @Test fun autoTestPermissionMustRemainInScope(){
        assertTrue(canRunAutomaticLocalTest(true,true,true,true,false,false,false,"a","a"))
        assertFalse(canRunAutomaticLocalTest(true,true,true,false,false,false,false,"a","a"))
        assertFalse(canRunAutomaticLocalTest(true,true,true,true,false,false,true,"a","a"))
        assertFalse(canRunAutomaticLocalTest(true,true,true,true,false,false,false,"a","b"))
        assertFalse(canRunAutomaticLocalTest(true,false,true,true,false,false,false,"a","a"))
    }
}
