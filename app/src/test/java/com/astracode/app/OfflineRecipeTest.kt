package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class OfflineRecipeTest {
    @Test fun jsonFormattingPreservesEscapesNumbersAndWhitespaceInStrings(){
        val raw="""{"x":"a  b\\n","n":1.00e+2,"empty":[],"nested":{"a":[true,null]}}"""
        val formatted=formatOfflineJson(raw)
        assertTrue(formatted.contains("a  b\\\\n"))
        assertTrue(formatted.contains("1.00e+2"))
        assertEquals(ContractJson(raw).parse(),ContractJson(formatted).parse())
        assertEquals(formatted,formatOfflineJson(formatted))
        assertTrue(runCatching{formatOfflineJson("""{"x":1,"x":2}""")}.isFailure)
    }
    @Test fun importsAreStrictAndDependenciesAreReal(){
        val r=OfflineRecipe("Offline",listOf(OfflineNode(OfflineAction.CHECK),OfflineNode(OfflineAction.GRADLE_TEST,after=setOf(1))))
        assertEquals(r,OfflineRecipe.decode(r.encode()))
        assertTrue(offlineBlocked(r.nodes[1],mapOf(1 to "FAIL")))
        assertFalse(offlineBlocked(r.nodes[1],mapOf(1 to "PASS")))
        assertTrue(runCatching{OfflineRecipe("Bad",listOf(OfflineNode(OfflineAction.SCRIPT,"",setOf(1)))).validate()}.isFailure)
        assertTrue(runCatching{OfflineRecipe("Bad",listOf(OfflineNode(OfflineAction.FORMAT_JSON,"../outside.json"))).validate()}.isFailure)
        val testCommand=offlineNodeCommand(OfflineAction.GRADLE_TEST,"","8.14.3")
        val apkCommand=offlineNodeCommand(OfflineAction.GRADLE_APK,"","8.14.3")
        assertTrue(testCommand.contains("--offline")&&testCommand.contains(":app:testDebugUnitTest"))
        assertTrue(apkCommand.contains(":app:assembleDebug"))
        assertFalse(testCommand.contains("sh gradlew"));assertFalse(apkCommand.contains("sh gradlew"))
        assertTrue(testCommand.contains("ASTRA_LOCAL_GRADLE:"))
        assertTrue(runCatching{offlineNodeCommand(OfflineAction.GRADLE_TEST,"")}.isFailure)
        assertTrue(runCatching{cachedOfflineGradleCommand("8.14.3",":app:publish")}.isFailure)
        assertTrue(offlineTriggerChanged("old","new"))
        assertFalse(offlineTriggerChanged(null,"new"))
    }
    @Test fun exactConflictMarkersAndNoAutomatedDelete(){
        val sources=mapOf("test.kt" to "hello\n<<<<<<< HEAD\n=======\n>>>>>>> branch\nx")
        assertEquals(listOf("test.kt:2","test.kt:3","test.kt:4"),offlineMergeMarkers(sources))
    }
}
