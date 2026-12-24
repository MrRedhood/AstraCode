package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class PortableEditorAppearanceTest{
    @Test fun settingsRoundTripWithCustomKeysAndMappedGesture(){
        val source=LocalEditorAppearance(ligatures="Off",lineHeight=25,cursor="Block",semantic=true,
            symbols=listOf("Tab","=>"),gestures=listOf("Undo","Cursor","Redo","None"))
        val encoded=PortableEditorAppearance.encode(source)
        assertEquals(source,PortableEditorAppearance.decode(encoded))
        assertFalse(encoded.contains("workspace"))
        assertTrue(runCatching{PortableEditorAppearance.decode(encoded.dropLast(1)+",\"account\":\"x\"}")}.isFailure)
    }
}
