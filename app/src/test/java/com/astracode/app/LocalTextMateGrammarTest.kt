package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class LocalTextMateGrammarTest{
    private val grammar="""{"scopeName":"source.example","name":"Example","fileTypes":["example"],"patterns":[{"include":"#comments"},{"name":"keyword.control.example","match":"\\b(entity|rule)\\b"},{"name":"string.quoted.double.example","begin":"\"","end":"\"","patterns":[{"name":"constant.character.escape.example","match":"\\\\."}]}],"repository":{"comments":{"patterns":[{"name":"comment.block.example","begin":"/\\*","end":"\\*/"}]}}}"""
    @Test fun actualRepositoryMatchAndBeginEndColoring(){
        val previous=LocalTextMateGrammars.current()
        try{
            val parsed=LocalTextMateGrammars.parse(grammar)
            LocalTextMateGrammars.installForTest(listOf(parsed))
            val source="entity /* rule\ncomment */ rule"
            val colors=findSyntaxHighlightSpans(source,"x.example")
            assertTrue(colors.any{it.start==0&&it.end==6&&it.style.color==SyntaxPalette.Keyword})
            assertTrue(colors.any{it.style.color==SyntaxPalette.Comment&&it.start<=10&&it.end>10})
            assertTrue(colors.any{it.start==source.lastIndexOf("rule")&&it.style.color==SyntaxPalette.Keyword})
            assertTrue(colors.zipWithNext().all{(a,b)->a.end<=b.start})
            val quoted="\"x\\\"rule\" entity"
            val quotedColors=findSyntaxHighlightSpans(quoted,"x.example")
            assertFalse(quotedColors.any{it.start==quoted.indexOf("rule")&&it.style.color==SyntaxPalette.Keyword})
            assertTrue(quotedColors.any{it.start==quoted.indexOf("entity")&&it.style.color==SyntaxPalette.Keyword})
            val visible=findSyntaxHighlightSpans(source,"x.example",2..2)
            assertTrue(visible.any{it.style.color==SyntaxPalette.Comment})
        }finally{LocalTextMateGrammars.installForTest(previous)}
    }
    @Test fun rejectsUnsupportedAndStopsExpensiveMatching(){
        listOf(
            """{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"include":"source.js"}]}""",
            """{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"include":"#a"}],"repository":{"a":{"include":"#a"}}}""",
            """{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"name":"keyword.x","match":"x","captures":{"1":{"name":"keyword.invalid"}}}]}""",
            """{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"match":"x","captures":{"0":{"patterns":[{"match":"x","name":"keyword.x"}]}}}]}"""
        ).forEach{assertTrue(runCatching{LocalTextMateGrammars.parse(it)}.isFailure)}
        for(regex in listOf("(a+)+$","a*a*a*a*b","a?a?a?a?b","b+(?:a?b+)?b","(?:a?){1000000}","(?:a?){10}","(a|aa)+b","a{99999}","(a|aa)(a|aa)(a|aa)(a|aa)(a|aa)(a|aa)(a|aa)")){
            val raw=org.json.JSONObject().put("scopeName","source.x").put("fileTypes",org.json.JSONArray().put("x"))
                .put("patterns",org.json.JSONArray().put(org.json.JSONObject().put("name","keyword.x").put("match",regex))).toString()
            assertTrue(regex,runCatching{LocalTextMateGrammars.parse(raw)}.isFailure)
        }
        val bounded=LocalTextMateGrammars.parse("""{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"name":"keyword.x","match":"a+b"}]}""")
        assertTrue(LocalTextMateGrammars.render(bounded,"aaab")!!.any{it.start==0&&it.end==4})
        // This accepted ordinary pattern can still require quadratic native
        // search when the suffix is missing. Work is declined before matcher.find.
        assertEquals(Long.MAX_VALUE,analyzeTextMateRegex("a+b").searchWork(14000,14000))
        assertNull(LocalTextMateGrammars.render(bounded,"a".repeat(14000)+"!"))
        val simple=LocalTextMateGrammars.parse("""{"scopeName":"source.x","fileTypes":["x"],"patterns":[{"name":"constant.numeric","match":"[0-9]+"}]}""")
        assertTrue(LocalTextMateGrammars.render(simple,"7".repeat(14000))!!.any{it.start==0&&it.end==14000})
    }
}
