package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class TextMateCommonCompatibilityTest{
    // Adapted structure of the official VS Code Syntax Highlight Guide basic
    // grammar: https://code.visualstudio.com/api/language-extensions/syntax-highlight-guide
    // Upstream file deliberately omits fileTypes (manifest supplies associations).
    private val recursive="""{"scopeName":"source.abc","patterns":[{"include":"#expression"}],"repository":{
        "expression":{"patterns":[{"include":"#letter"},{"include":"#paren-expression"}]},
        "letter":{"match":"a|b|c","name":"keyword.letter"},
        "paren-expression":{"begin":"\\(","end":"\\)","beginCaptures":{"0":{"name":"punctuation.paren.open"}},
          "endCaptures":{"0":{"name":"punctuation.paren.close"}},"name":"expression.group","patterns":[{"include":"#expression"}]}
    }}"""
    @Test fun documentedRecursiveParenthesesAndDelimiterCaptures(){
        assertTrue(runCatching{LocalTextMateGrammars.parse(recursive)}.isFailure)
        val grammar=LocalTextMateGrammars.parse(recursive,listOf("abc"))
        val source="a (b) x ((c xyz)) (a"
        val colors=LocalTextMateGrammars.render(grammar,source)!!
        assertTrue(colors.zipWithNext().all{(a,b)->a.end<=b.start})
        source.indices.filter{source[it] in "()abc"}.forEach{index->
            val expected=if(source[index] in "()")SyntaxPalette.Annotation else SyntaxPalette.Keyword
            assertTrue("Wrong color at $index",colors.any{it.start<=index&&it.end>index&&it.style.color==expected})
        }
        assertTrue(colors.none{it.start<=source.indexOf('x')&&it.end>source.indexOf('x')})
        assertEquals(listOf("abc"),LocalTextMateGrammars.parse(grammar.raw).extensions)
        assertNull(LocalTextMateGrammars.render(grammar,"(".repeat(20)+"a"+")".repeat(20)))
        assertNull(LocalTextMateGrammars.render(grammar,"(".repeat(10000)))
    }
    @Test fun subgroupCapturesAndContentNameDoNotOverlap(){
        val grammar=LocalTextMateGrammars.parse("""{"scopeName":"source.x","fileTypes":["x"],"patterns":[
          {"match":"(let) ([a-z]+)(=([0-9]+))?","captures":{"1":{"name":"keyword.other"},"2":{"name":"variable.x"},"4":{"name":"constant.numeric.x"}}},
          {"begin":"\\[","end":"\\]","name":"meta.outer","contentName":"string.x","captures":{"0":{"name":"punctuation.x"}}}
        ]}""")
        val source="let item=7 [inside] let next"
        val spans=LocalTextMateGrammars.render(grammar,source)!!
        assertTrue(spans.zipWithNext().all{(a,b)->a.end<=b.start})
        fun at(word:String,color:androidx.compose.ui.graphics.Color){
            val i=source.indexOf(word)
            assertTrue(spans.any{it.start<=i&&it.end>=i+word.length&&it.style.color==color})
        }
        at("let",SyntaxPalette.Keyword);at("item",SyntaxPalette.Property);at("7",SyntaxPalette.Number)
        at("[",SyntaxPalette.Annotation);at("]",SyntaxPalette.Annotation);at("inside",SyntaxPalette.String)
        at("next",SyntaxPalette.Property)
    }
    @Test fun nonConsumingAndMissingCyclesStillRejected(){
        listOf(
          """{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"include":"#a"}],"repository":{"a":{"patterns":[{"include":"#b"}]},"b":{"include":"#a"}}}""",
          """{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"begin":"a","end":"b","patterns":[{"include":"#missing"}]}]}""",
          """{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"include":"source.other"}]}"""
        ).forEach{assertTrue(runCatching{LocalTextMateGrammars.parse(it)}.isFailure)}
    }
}
