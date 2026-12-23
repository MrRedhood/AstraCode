package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectFlagsTest {
    private val example=ProjectFlags(flags=mapOf("NEW_HOME" to FlagValues(true,false,true),"EXPERIMENT" to FlagValues(false,true,false)))
    @Test fun manifestRoundTripAndGeneratedEnvironmentValues() {
        assertEquals(example,ProjectFlags.decode(example.encode()))
        val development=example.source()
        val staged=example.copy(environment=FlagEnvironment.STAGING).source()
        assertTrue(development.contains("FLAG_NEW_HOME: Boolean = true"))
        assertTrue(staged.contains("FLAG_NEW_HOME: Boolean = false"))
        assertTrue(staged.contains("FLAG_EXPERIMENT: Boolean = true"))
        assertTrue(staged.contains("else -> throw IllegalArgumentException"))
        val js=example.copy(language=FlagLanguage.JAVASCRIPT,output="AstraFlags.js").source()
        assertTrue(js.contains("\"NEW_HOME\": true"))
        assertTrue(js.contains("Object.freeze"))
        val py=example.copy(language=FlagLanguage.PYTHON,output="AstraFlags.py").source()
        assertTrue(py.contains("\"NEW_HOME\": True"))
        assertTrue(py.contains("return ASTRA_FLAGS[name]"))
    }
    @Test fun transactionPreservesUnrelatedAndManuallyEditedFiles() {
        assertEquals(2,flagRevisions(null,null,example).size)
        assertTrue(runCatching { flagRevisions(null,"user-authored",example) }.isFailure)
        val next=example.copy(environment=FlagEnvironment.PRODUCTION)
        assertEquals(2,flagRevisions(example.encode(),example.source(),next).size)
        assertTrue(runCatching { flagRevisions(example.encode(),example.source()+"// user changes",next) }.isFailure)
        assertTrue(runCatching { flagRevisions(example.encode(),example.source(),next.copy(output="AstraFlags.kt")) }.isFailure)
        assertTrue(flagRevisions(example.encode(),example.source(),example).isEmpty())
    }
    @Test fun rejectsUnsafePathsNamesAndManifestTypes() {
        assertTrue(runCatching { example.copy(output="../AstraFlags.kt").source() }.isFailure)
        assertTrue(runCatching { example.copy(kotlinPackage="class").source() }.isFailure)
        assertTrue(runCatching { example.copy(flags=mapOf("BAD\"NAME" to FlagValues())).source() }.isFailure)
        assertTrue(runCatching { ProjectFlags.decode(example.encode().replace("\"development\": true","\"development\": \"true\"")) }.isFailure)
        assertFalse(FlagValues().toggle(FlagEnvironment.DEVELOPMENT).enabled(FlagEnvironment.PRODUCTION))
        assertTrue(FlagValues().toggle(FlagEnvironment.DEVELOPMENT).enabled(FlagEnvironment.DEVELOPMENT))
    }
}
