package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class EditorAppearancePrefsTest{
    @Test fun visibleWhitespacePreservesUtf16Length(){
        val original="    val x = \"a b\"\t😀\n  z"
        val all=LocalEditorAppearance(whitespace="All whitespace").glyphs(original)
        assertEquals(original.length,all.length);assertTrue(all.startsWith("····"));assertTrue("→😀" in all)
        val leading=LocalEditorAppearance(whitespace="Indent guides").glyphs(original)
        assertTrue(leading.startsWith("│   val x"));assertTrue("\"a b\"" in leading)
        assertEquals(original,LocalEditorAppearance().glyphs(original))
    }
    @Test fun customKeysAndNumbersAreStrict(){
        val custom=LocalEditorAppearance(numbers="On",symbols=listOf("Tab","=>"))
        assertTrue(custom.showNumbers(false))
        assertFalse(LocalEditorAppearance(numbers="Off").showNumbers(true))
        assertTrue(runCatching{LocalEditorAppearance(symbols=listOf("x","x"))}.isFailure)
        assertTrue(runCatching{LocalEditorAppearance(symbols=listOf("a\nb"))}.isFailure)
    }
}
