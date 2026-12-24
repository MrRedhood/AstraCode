package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class OfflineDialectHighlightTest {
    private fun painted(text:String,path:String,word:String,color:androidx.compose.ui.graphics.Color){
        val index=text.indexOf(word)
        assertTrue("Missing fixture word",index>=0)
        assertTrue("$path should color $word",findSyntaxHighlightSpans(text,path).any{
            it.start<=index && it.end>=index+word.length && it.style.color==color
        })
    }
    @Test fun nativeCommentAndKeywordConventions(){
        painted("DIM x AS Integer ' comment","demo.vb","DIM",SyntaxPalette.Keyword)
        painted("DIM x AS Integer ' comment","demo.vb","' comment",SyntaxPalette.Comment)
        painted("PROGRAM hello ! comment","demo.f90","PROGRAM",SyntaxPalette.Keyword)
        painted("PROGRAM hello ! comment","demo.f90","! comment",SyntaxPalette.Comment)
        painted("begin (* comment *) end","demo.pas","(* comment *)",SyntaxPalette.Comment)
        painted("module A is\n-- comment","demo.adb","-- comment",SyntaxPalette.Comment)
        painted("defun f () ; comment","demo.lisp","; comment",SyntaxPalette.Comment)
        painted("let foo = (* comment *) 1","demo.ml","(* comment *)",SyntaxPalette.Comment)
        painted("query demo { # comment\n name }","demo.graphql","# comment",SyntaxPalette.Comment)
        painted("resource x { /* comment */ }","demo.tf","/* comment */",SyntaxPalette.Comment)
    }
    @Test fun visibleWindowRemembersBoundedMultilineState(){
        val code="/* first\nval inside = 1\n*/\nval outside = 2"
        val starts=syntaxSourceLineStarts(code)
        val spans=findSyntaxHighlightSpans(code,"demo.kt",2..2,starts)
        assertEquals(1,spans.size)
        assertEquals(SyntaxPalette.Comment,spans.single().style.color)
        assertEquals(starts[1],spans.single().start)
        assertEquals(starts[2],spans.single().end)
        val raw="val text = \"\"\"first\nval inside = 1\nend\"\"\""
        val rawSpans=findSyntaxHighlightSpans(raw,"demo.kt",2..2)
        assertEquals(SyntaxPalette.String,rawSpans.single().style.color)
    }
}
