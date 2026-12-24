package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class SmartTabMetadataTest{
    @Test fun caretLocationsRequireExactSavedContentAndSupportOlderSessions(){
        val saved="one\n😀 two"
        val caret=SmartTabCaret(8,contentId(saved.toByteArray(Charsets.UTF_8)))
        val session=SmartTabSession(listOf("a.kt"),"a.kt",SmartTabMetadata(),mapOf("a.kt" to caret))
        assertEquals(session,SmartTabSession.parse(session.json()))
        assertEquals(8,currentSmartTabCaret(caret,saved))
        assertNull(currentSmartTabCaret(caret,saved+" changed"))
        val jump=smartTabCaret("a.kt",8,saved)
        assertEquals(2,jump.line)
        assertEquals(8,jump.offset(saved))
        val legacy=SmartTabSession.parse("""{"paths":["a.kt"],"active":null,"pinned":[],"groups":{}}""")
        assertTrue(legacy.carets.isEmpty())
    }
    @Test fun pinsAndGroupsFollowWorkspaceRename(){
        val data=SmartTabMetadata().pin("a.kt").group("a.kt","App").rewrite{it.replace("a.kt","b.kt")}
        assertEquals(setOf("b.kt"),data.pinned)
        assertEquals("App",data.groups["b.kt"])
        assertTrue(data.label("b.kt").contains("App"))
        assertTrue(runCatching{SmartTabSession(listOf("../x"),null,SmartTabMetadata())}.isFailure)
    }
}
