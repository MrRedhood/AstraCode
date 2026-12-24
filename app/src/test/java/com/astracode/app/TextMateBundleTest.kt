package com.astracode.app

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class TextMateBundleTest {
    // Valid TextMate JSON grammar objects. A host template delegates embedded
    // expression blocks to a separate declared grammar, including a repository
    // rule of a third grammar. This is the standard scope#rule include shape.
    private val template="""{"scopeName":"text.template","fileTypes":["tpl"],"patterns":[
      {"name":"keyword.host","match":"host"},
      {"name":"meta.embedded","begin":"<code>","end":"</code>","patterns":[{"include":"source.expression"}]}
    ],"repository":{"word":{"name":"comment.host","match":"let"}}}"""
    private val expression="""{"scopeName":"source.expression","fileTypes":[],"patterns":[
      {"include":"#word"},{"include":"source.lexical#literal"},
      {"name":"meta.group","begin":"\\(","end":"\\)","patterns":[{"include":"source.expression"}]}
    ],"repository":{"word":{"name":"keyword.expression","match":"let"}}}"""
    private val lexical="""{"scopeName":"source.lexical","fileTypes":["lex"],"patterns":[{"include":"#literal"}],
      "repository":{"literal":{"name":"constant.numeric.literal","match":"[0-9]+"}}}"""

    @Test fun embeddedScopesUseTheirOwnRepositoryAndCrossScopeRepositoryRule(){
        val previous=LocalTextMateGrammars.current()
        try{
            val items=LocalTextMateGrammars.parseBundle("[$template,$expression,$lexical]")
            LocalTextMateGrammars.installForTest(items)
            assertEquals("text.template",LocalTextMateGrammars.match("demo.tpl")?.scope)
            assertNull(LocalTextMateGrammars.match("demo.expression"))
            assertEquals("source.lexical",LocalTextMateGrammars.match("demo.lex")?.scope)
            val text="host let <code>(let 12 (let 34))</code> let host"
            val spans=findSyntaxHighlightSpans(text,"demo.tpl")
            assertTrue(spans.zipWithNext().all{(a,b)->a.end<=b.start})
            fun at(index:Int,color:Color)=assertTrue("Expected color at $index",spans.any{it.start<=index&&it.end>index&&it.style.color==color})
            at(0,SyntaxPalette.Keyword)
            at(text.indexOf("let",text.indexOf("<code>")),SyntaxPalette.Keyword)
            at(text.indexOf("12"),SyntaxPalette.Number)
            at(text.indexOf("34"),SyntaxPalette.Number)
            assertFalse(spans.any{it.style.color==SyntaxPalette.Comment})
            assertFalse(spans.any{it.start<=text.lastIndexOf("let")&&it.end>text.lastIndexOf("let")})
            assertTrue(findSyntaxHighlightSpans("456","demo.lex").any{it.style.color==SyntaxPalette.Number})
            val deep="<code>"+"(".repeat(20)+"let"+")".repeat(20)+"</code>"
            assertNull(LocalTextMateGrammars.render(items.first(),deep))
            LocalTextMateGrammars.installForTest(listOf(LocalTextMateGrammars.parse(lexical)))
            // Old snapshot cannot mix its rules with a newer set.
            assertNull(LocalTextMateGrammars.render(items.first(),"<code>let</code>"))
        }finally{LocalTextMateGrammars.installForTest(previous)}
    }

    @Test fun invalidExternalGraphsFailBeforeInstallation(){
        val other="""{"scopeName":"source.other","fileTypes":[],"patterns":[{"include":"text.template"}]}"""
        val cyclic=template.replace("\"source.expression\"","\"source.other\"").replace(
            "{\"name\":\"keyword.host\",\"match\":\"host\"}","{\"include\":\"source.other\"}")
        val invalid=listOf(
            "[$template,$expression]", // missing third scope
            "[$template,$expression,${lexical.replace("#literal","#unknown") }]", // missing repo
            "[$cyclic,$other]", // non-consuming cross-scope recursion
            "[$template,$template,$expression,$lexical]", // duplicate scope
            "[$template,$expression,${lexical.replace("\"lex\"","\"tpl\"")}]", // extension conflict
            "["+(1..7).joinToString(","){lexical.replace("source.lexical","source.lexical$it").replace("\"lex\"","\"lex$it\"")}+"]",
            """[{"scopeName":"source.bad","fileTypes":["bad"],"patterns":[{"include":"https://example.test/x"}]}]""",
            """[{"scopeName":"source.bad","fileTypes":["bad"],"patterns":[{"include":"source.bad#missing"}]}]"""
        )
        invalid.forEach{assertTrue(it.take(120),runCatching{LocalTextMateGrammars.parseBundle(it)}.isFailure)}
    }

    @Test fun expensiveExternalNestedQuantificationRejectedBeforeCompileAndOrdinarySearchIsBounded(){
        val previous=LocalTextMateGrammars.current()
        try{
            val costly="""{"scopeName":"source.expensive","fileTypes":[],"patterns":[{"name":"keyword.bad","match":"(a+)+$"}]}"""
            val host="""{"scopeName":"text.expensive","fileTypes":["costly"],"patterns":[{"include":"source.expensive"}]}"""
            assertTrue(runCatching{LocalTextMateGrammars.parseBundle("[$host,$costly]")}.isFailure)
            assertEquals(previous,LocalTextMateGrammars.current())
            val ordinary=costly.replace("(a+)+$","a+b")
            val bundle=LocalTextMateGrammars.parseBundle("[$host,$ordinary]")
            LocalTextMateGrammars.installForTest(bundle)
            assertTrue(LocalTextMateGrammars.render(bundle.first(),"aaab")!!.isNotEmpty())
            assertNull(LocalTextMateGrammars.render(bundle.first(),"a".repeat(14000)+"!"))
        }finally{LocalTextMateGrammars.installForTest(previous)}
    }
}
