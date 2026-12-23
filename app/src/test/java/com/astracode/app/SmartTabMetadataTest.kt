package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class SmartTabMetadataTest{
    @Test fun pinsAndGroupsFollowWorkspaceRename(){
        val data=SmartTabMetadata().pin("a.kt").group("a.kt","App").rewrite{it.replace("a.kt","b.kt")}
        assertEquals(setOf("b.kt"),data.pinned)
        assertEquals("App",data.groups["b.kt"])
        assertTrue(data.label("b.kt").contains("App"))
        assertTrue(runCatching{SmartTabSession(listOf("../x"),null,SmartTabMetadata())}.isFailure)
    }
}
