package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.regex.Pattern

class TextMateLineLocalTest{
    private fun grammar(pattern:String)=LocalTextMateGrammars.parse(JSONObject()
        .put("scopeName","source.linefixture").put("fileTypes",JSONArray().put("linefixture"))
        .put("patterns",JSONArray().put(JSONObject().put("name","keyword.fixture").put("match",pattern))).toString())

    @Test fun actualLargeMultilineHighlightsEqualUnmodifiedMatcherIncludingCrLfAndAnchors(){
        val text=buildString{
            repeat(160){line->
                append(when(line){
                    0,75,159->"// hello world"
                    40,120->"let \"quoted value\" tail"
                    55->"élet 42"
                    else->"01234567890123456789"
                })
                append(if(line%2==0)"\r\n" else "\n")
            }
        }
        assertTrue(text.length>2048)
        val prior=LocalTextMateGrammars.current()
        try{
            for(pattern in listOf("^//.*$", "\\b[a-z]+\\b", "\"[^\"\\n\\r]*\"")){
                val cost=analyzeTextMateRegex(pattern)
                assertTrue(pattern,cost.lineFeedLocal&&cost.backtracking&&cost.repeated)
                assertTrue(pattern,cost.searchWork(text,0,text.length)<8_000_000L)
                val imported=grammar(pattern)
                LocalTextMateGrammars.installForTest(listOf(imported))
                val matcher=Pattern.compile(pattern,Pattern.MULTILINE).matcher(text)
                val expected=mutableListOf<Pair<Int,Int>>()
                while(matcher.find())expected+=matcher.start() to matcher.end()
                assertTrue(expected.isNotEmpty())
                val actual=findSyntaxHighlightSpans(text,"demo.linefixture")
                    .filter{it.style.color==SyntaxPalette.Keyword}
                    .map{it.start to it.end}
                assertEquals(pattern,expected,actual)
            }
        }finally{LocalTextMateGrammars.installForTest(prior)}
    }

    @Test fun proofDoesNotApproveCrossLineUnknownOrUnboundedSearch(){
        val lines="12345\r\n".repeat(400)
        for(pattern in listOf("a+\\n", "\\s+foo", "[^x]*y","\\p{L}+a","[^\\p{L}]+a","\\b\\w+\\b")){
            val cost=analyzeTextMateRegex(pattern)
            assertFalse(pattern,cost.lineFeedLocal)
            assertEquals(pattern,Long.MAX_VALUE,cost.searchWork(lines,0,lines.length))
        }
        assertTrue(analyzeTextMateRegex("[^\\p{L}\\n]+a").lineFeedLocal)
        assertFalse(analyzeTextMateRegex("[^\\p{L}]+a").lineFeedLocal)
        // Unknown Unicode classes never prove disjointness after negation.
        assertTrue(runCatching{grammar("[^\\p{L}]*[0-9]*x")}.isFailure)
        val single="a".repeat(2049)+"\nb"
        val local=analyzeTextMateRegex("a+b")
        assertTrue(local.lineFeedLocal)
        assertEquals(Long.MAX_VALUE,local.searchWork(single,0,single.length))
        assertNull(LocalTextMateGrammars.render(grammar("a+b"),single))
        // A large number of individually short lines still cannot evade the
        // same aggregate work budget.
        val manyLines=("a".repeat(100)+"\n").repeat(1000)
        assertTrue(local.searchWork(manyLines,0,manyLines.length)>8_000_000L)
        assertNull(LocalTextMateGrammars.render(grammar("a+b"),manyLines))
    }
}
