package com.astracode.app
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test
class EditorRecordedMacroSafetyTest{
    @Test fun recordingStopsWhenSourceChangesOutsideInputPath(){
        val state=AdvancedEditorSession()
        val start=TextFieldValue("abc",TextRange(3))
        state.toggleRecord(start)
        assertTrue(state.recording)
        var actual=start
        state.input(start,TextFieldValue("abcx",TextRange(4)),{actual=it;true},{})
        state.reconcile(actual)
        assertTrue(state.recording)
        assertEquals(1,state.macro.size)
        state.reconcile(TextFieldValue("external",TextRange(2)))
        assertFalse(state.recording)
        assertEquals(1,state.macro.size)
    }
    @Test fun normalizesDistinctIdentifierTokenPatternsWithoutClaimingExactEquality(){
        val tree=LocalStructure.parse("a.kt","fun f(){ val item=1; println(item) }\nfun g(){ val count=2; println(count) }")
        assertTrue(LocalStructure.duplicateBodies(tree).isEmpty())
        assertTrue(LocalStructure.duplicatePatterns(tree).any{it.size==2})
    }
}
