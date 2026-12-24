package com.astracode.app

import androidx.compose.ui.text.AnnotatedString
import com.astracode.connectors.GitBlameLine
import com.astracode.connectors.GitBlamePage
import org.junit.Assert.*
import org.junit.Test

class EditorInlineBlameTest{
    @Test fun committedMetadataIsBesideSourceAndNeverPartOfEditableText(){
        val source="val x=1\nval y=2"
        val first="a".repeat(40);val second="b".repeat(40)
        val page=GitBlamePage(second,listOf(GitBlameLine(1,first,"First",1,"Initial"),GitBlameLine(2,second,"Second",2,"Edit")))
        val hints=editorBlameHints(source,page)
        val display=codeFoldingVisualTransformation(emptyList(),emptySet(),showLineNumbers=false,
            blameHints=hints).filter(AnnotatedString(source))
        val output=display.text.text
        assertTrue(output.lines()[0].startsWith("val x=1  · aaaaaaaa · First"))
        assertTrue(output.lines()[1].startsWith("val y=2  · bbbbbbbb · Second"))
        val end1=source.indexOf('\n');val virtual1=output.indexOf("aaaaaaaa")
        assertEquals(end1,display.offsetMapping.transformedToOriginal(virtual1))
        assertEquals(end1,display.offsetMapping.originalToTransformed(end1))
        val virtual2=output.indexOf("bbbbbbbb")
        assertEquals(source.length,display.offsetMapping.transformedToOriginal(virtual2))
        assertEquals(output.indexOf("  · bbbbbbbb"),display.offsetMapping.originalToTransformed(source.length))
        assertTrue((0..source.length).zipWithNext().all{(x,y)->
            display.offsetMapping.originalToTransformed(x)<=display.offsetMapping.originalToTransformed(y)
        })
    }
}
