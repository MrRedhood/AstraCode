package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class EditorGesturePreferencesTest{
    @Test fun dominantSwipeUsesConfiguredDirection(){
        val appearance=LocalEditorAppearance(gestures=listOf("Undo","Redo","Indent","Definition"))
        assertEquals("Undo",appearance.gestureFor(-50f,10f))
        assertEquals("Redo",appearance.gestureFor(50f,-2f))
        assertEquals("Indent",appearance.gestureFor(2f,-60f))
        assertEquals("Definition",appearance.gestureFor(-3f,70f))
        assertTrue(runCatching{LocalEditorAppearance(gestures=listOf("arbitrary command","Cursor","Cursor","Cursor"))}.isFailure)
    }
}
