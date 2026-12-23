package com.astracode.app
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.astracode.connectors.Snippet
import org.junit.Assert.*
import org.junit.Test
class ReusableSnippetEditorTest{
    @Test fun reusableMultiSlotSnippetMirrorsAndShiftsFields(){
        val snippet=Snippet("pair","p","val ${'$'}{1:name} = ${'$'}{2:value}; print(${'$'}1)${'$'}0")
        val result=EditorAdvancedText.fromSnippet(TextFieldValue(""),snippet)
        val a=result.value.selection.min;val b=result.value.selection.max
        val next=TextFieldValue(result.value.text.replaceRange(a,b,"item"),TextRange(a+4))
        val mirrored=requireNotNull(EditorAdvancedText.mirrorPlaceholder(result.value,next,result.session))
        assertEquals("val item = value; print(item)",mirrored.first.text)
        val second=mirrored.second.ranges[1]
        assertEquals("value",mirrored.first.text.substring(second.start,second.end))
    }
    @Test fun wrapsCompleteLinesInRealLanguageBlocks(){
        val source="    run()\n    done()\n"
        val value=TextFieldValue(source,TextRange(0,source.length))
        val wrapped=EditorAdvancedText.surroundBlock(value,"Main.kt","if")
        assertEquals("    if (condition) {\n        run()\n        done()\n    }\n",wrapped.value.text)
        assertEquals("condition",wrapped.value.text.substring(wrapped.value.selection.min,wrapped.value.selection.max))
    }
}
