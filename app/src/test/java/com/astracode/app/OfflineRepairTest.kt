package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class OfflineRepairTest{
    @Test fun onlyOptInValidJsonIsFormatted(){
        val raw="""{"a":1}"""
        assertEquals(raw,offlineJsonOnSave("data.json",raw,false))
        assertEquals(raw,offlineJsonOnSave("data.txt",raw,true))
        assertEquals("{\"a\":",offlineJsonOnSave("data.json","{\"a\":",true))
        assertEquals("{\n  \"a\": 1\n}\n",offlineJsonOnSave("data.json",raw,true))
    }
    @Test fun trailingCommaRepairOnlyWhenStrictlyValid(){
        val input="""{"x":"comma,}", "items":[1,2,],}"""
        assertEquals("""{"x":"comma,}", "items":[1,2]}""",repairOfflineJsonTrailingComma(input))
        assertNull(repairOfflineJsonTrailingComma("""{"x":"comma,}"}"""))
        assertNull(repairOfflineJsonTrailingComma("""{"x":[1,,]}"""))
        assertNull(repairOfflineJsonTrailingComma("{,}"));assertNull(repairOfflineJsonTrailingComma("[,]"))
        assertNull(repairOfflineJsonTrailingComma("""{"x":1,"x":2,}"""))
    }
    @Test fun affectedGradleModuleSelectionIsConservative(){
        val paths=setOf("gradlew","settings.gradle","app/build.gradle","lib/build.gradle.kts","app/src/Main.kt","lib/src/Other.kt")
        val command=affectedOfflineTests(setOf("app/src/Main.kt"),paths,"8.14.3").single()
        assertTrue(command.endsWith(":app:testDebugUnitTest"));assertFalse(command.contains("sh gradlew"))
        assertTrue(runCatching{affectedOfflineTests(setOf("app/src/Main.kt"),paths)}.isFailure)
        val all=affectedOfflineTests(setOf("settings.gradle"),paths,"8.14.3")
        assertEquals(2,all.size);assertTrue(all[0].endsWith(":app:testDebugUnitTest")&&all[1].endsWith(":lib:testDebugUnitTest"))
        assertTrue(all.none{it.contains("sh gradlew")})
        assertTrue(affectedOfflineTests(setOf("README.md"),paths).isEmpty())
        assertEquals(listOf("python -m unittest discover"),affectedOfflineTests(setOf("server.py"),setOf("server.py")))
    }
}
