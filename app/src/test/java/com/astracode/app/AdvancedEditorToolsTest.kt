package com.astracode.app

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class AdvancedEditorToolsTest {
    @Test fun actualTypingMirrorsSelectedIdentifiersThenCollapsedCarets() {
        val text="let foo = foo + foobar"
        val start=TextFieldValue(text,TextRange(4,7))
        val session=MultiCursorEditing.occurrences(start)
        assertEquals(2,session.ranges.size)
        val edited=TextFieldValue("let item = foo + foobar",TextRange(8))
        val first=requireNotNull(MultiCursorEditing.mirror(start,edited,session))
        assertEquals("let item = item + foobar",first.value.text)
        val primary=first.value.selection.end
        val typed=TextFieldValue(first.value.text.replaceRange(primary,primary,"2"),TextRange(primary+1))
        val second=requireNotNull(MultiCursorEditing.mirror(first.value,typed,first.session))
        assertEquals("let item2 = item2 + foobar",second.value.text)
        assertNull(MultiCursorEditing.mirror(start,edited.copy(composition=TextRange(4,8)),session))
    }
    @Test fun rectangularColumnEditsAndNoShortLinePadding() {
        val source=TextFieldValue("abc\ndef\nghi",TextRange(1,10))
        val session=MultiCursorEditing.column(source)
        val primary=source.copy(selection=session.ranges[session.primary].selection())
        val typed=TextFieldValue(source.text.replaceRange(primary.selection.min,primary.selection.max,"X"))
        assertEquals("aXc\ndXf\ngXi",requireNotNull(MultiCursorEditing.mirror(primary,typed,session)).value.text)
        assertTrue(runCatching{MultiCursorEditing.column(TextFieldValue("abcd\nx\nzzzz",TextRange(3,10)))}.isFailure)
    }
    @Test fun selectionSurroundTemplateAndMacro() {
        val surrounded=EditorAdvancedText.surround(TextFieldValue("abc",TextRange(0,3)),"(",")")
        assertEquals("(abc)",surrounded.text);assertEquals(TextRange(1,4),surrounded.selection)
        val template=EditorAdvancedText.template(TextFieldValue(""),"x.kt")
        val changed=template.value.copy(text=template.value.text.replaceRange(template.value.selection.min,template.value.selection.max,"f"),selection=TextRange(5))
        val updated=requireNotNull(EditorAdvancedText.updatePlaceholder(template.value,changed,template.session))
        assertEquals("parameter",changed.text.substring(updated.ranges[1].start,updated.ranges[1].end))
        val old=TextFieldValue("hello hello",TextRange(0,5))
        val next=TextFieldValue("bye hello",TextRange(3))
        val step=requireNotNull(captureMacroStep(old,next))
        assertEquals("hello bye",replayMacro(old.copy(selection=TextRange(6,11)),listOf(step)).text)
    }
}
