package dev.astra.starter
import org.junit.Assert.*
import org.junit.Test
class NotesActivityTest{
    @Test fun preservesExactlyAndRejectsOverLimit(){
        assertEquals("  note\n",checkedNote("  note\n"))
        assertEquals(20000,checkedNote("a".repeat(20000)).length)
        assertTrue(runCatching{checkedNote("a".repeat(20001))}.isFailure)
    }
}
