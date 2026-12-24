package com.astracode.app
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class LocalTextMatePersistenceTest{
    @Test fun selectedGrammarReloadsFromAppPrivateSettings(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=LocalTextMateGrammars.current()
        try {
            LocalTextMateGrammars.reset(context)
            LocalTextMateGrammars.save(context,"""{"scopeName":"source.fixture","patterns":[{"match":"(hello)","captures":{"1":{"name":"keyword.x"}}}]}""",listOf("tmpgrammar"))
            LocalTextMateGrammars.installForTest(emptyList())
            LocalTextMateGrammars.load(context)
            assertEquals("source.fixture",LocalTextMateGrammars.match("x.tmpgrammar")?.scope)
            assertTrue(findSyntaxHighlightSpans("hello", "x.tmpgrammar").any{it.style.color==SyntaxPalette.Keyword})
        }finally{
            LocalTextMateGrammars.reset(context)
            if(prior.isNotEmpty())LocalTextMateGrammars.save(context,prior.joinToString(",","[","]"){it.raw})
        }
    }
    @Test fun multiGrammarBundleReloadsAtomicallyThroughEditorHighlighting(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=LocalTextMateGrammars.current()
        val host="""{"scopeName":"text.androidtemplate","fileTypes":["testtmpl"],"patterns":[{"name":"meta.embedded","begin":"<code>","end":"</code>","patterns":[{"include":"source.androidexpr#keywords"}]}]}"""
        val dep="""{"scopeName":"source.androidexpr","fileTypes":[],"patterns":[{"include":"#keywords"}],"repository":{"keywords":{"name":"keyword.control","match":"let"}}}"""
        try{
            LocalTextMateGrammars.reset(context)
            LocalTextMateGrammars.save(context,"[$host,$dep]")
            val source="<code>let</code>"
            val initial=findSyntaxHighlightSpans(source,"fixture.testtmpl")
            assertTrue(initial.any{it.start==6&&it.end==9&&it.style.color==SyntaxPalette.Keyword})
            // A broken dependency replacement cannot overwrite the private settings.
            val broken=dep.replace("#keywords","#missing")
            assertTrue(runCatching{LocalTextMateGrammars.save(context,"[$broken]")}.isFailure)
            LocalTextMateGrammars.installForTest(emptyList())
            LocalTextMateGrammars.load(context)
            assertEquals(2,LocalTextMateGrammars.current().size)
            assertEquals("text.androidtemplate",LocalTextMateGrammars.match("fixture.testtmpl")?.scope)
            assertNull(LocalTextMateGrammars.match("fixture.androidexpr"))
            val restored=findSyntaxHighlightSpans(source,"fixture.testtmpl")
            assertEquals(initial,restored)
            // Unsafe native regexes are rejected before either compile or the
            // empty-input probe; unsuccessful replacement preserves the whole set.
            for(regex in listOf("(a+)+$","a*a*a*a*b","a?a?a?a?b","(?:a?){1000000}","(a|aa)+b")){
                val risky=dep.replace("\"let\"","\"$regex\"")
                assertTrue(regex,runCatching{LocalTextMateGrammars.save(context,"[$risky]")}.isFailure)
                assertEquals(initial,findSyntaxHighlightSpans(source,"fixture.testtmpl"))
            }
            LocalTextMateGrammars.installForTest(emptyList())
            LocalTextMateGrammars.load(context)
            assertEquals(initial,findSyntaxHighlightSpans(source,"fixture.testtmpl"))
            // The ordinary single repeat is still supported, with a native
            // search work limit preventing a large missing-suffix scan.
            LocalTextMateGrammars.save(context,"["+dep.replace("\"let\"","\"a+b\"")+"]")
            val installed=LocalTextMateGrammars.match("fixture.testtmpl")!!
            assertTrue(LocalTextMateGrammars.render(installed,"<code>aaab</code>")!!.any{it.style.color==SyntaxPalette.Keyword})
            assertNull(LocalTextMateGrammars.render(installed,"<code>"+"a".repeat(14000)+"!</code>"))
        }finally{
            LocalTextMateGrammars.reset(context)
            if(prior.isNotEmpty())LocalTextMateGrammars.save(context,prior.joinToString(",","[","]"){it.raw})
        }
    }

    @Test fun largeCrLfDocumentUsesNativeLineLocalRegexWithoutBoundaryChanges(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=LocalTextMateGrammars.current()
        val source=buildString{
            repeat(140){i->
                append(when(i){
                    0,70,139->"// word anchor"
                    40->"let \"quoted text\" tail"
                    80->"élet"
                    else->"0123456789012345"
                })
                append(if(i%2==0)"\r\n" else "\n")
            }
        }
        assertTrue(source.length>2048)
        try{
            LocalTextMateGrammars.reset(context)
            for(regex in listOf("^//.*$", "\\b[a-z]+\\b","\"[^\"\\n\\r]*\"")){
                val raw=org.json.JSONObject().put("scopeName","source.androidlines")
                    .put("fileTypes",org.json.JSONArray().put("androidlines"))
                    .put("patterns",org.json.JSONArray().put(org.json.JSONObject().put("name","keyword.fixture").put("match",regex))).toString()
                LocalTextMateGrammars.save(context,raw)
                LocalTextMateGrammars.installForTest(emptyList())
                LocalTextMateGrammars.load(context)
                val matcher=java.util.regex.Pattern.compile(regex,java.util.regex.Pattern.MULTILINE).matcher(source)
                val expected=mutableListOf<Pair<Int,Int>>()
                while(matcher.find())expected+=matcher.start() to matcher.end()
                assertTrue(expected.isNotEmpty())
                val actual=findSyntaxHighlightSpans(source,"fixture.androidlines")
                    .filter{it.style.color==SyntaxPalette.Keyword}.map{it.start to it.end}
                assertEquals(regex,expected,actual)
            }
        }finally{
            LocalTextMateGrammars.reset(context)
            if(prior.isNotEmpty())LocalTextMateGrammars.save(context,prior.joinToString(",","[","]"){it.raw})
        }
    }
}
