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
            // Native Android regex also must not attempt a nested exponential pattern.
            val risky=dep.replace("\"let\"","\"(a+)+$\"")
            LocalTextMateGrammars.save(context,"[$risky]")
            val installed=LocalTextMateGrammars.match("fixture.testtmpl")!!
            assertNull(LocalTextMateGrammars.render(installed,"<code>"+"a".repeat(14000)+"!</code>"))
        }finally{
            LocalTextMateGrammars.reset(context)
            if(prior.isNotEmpty())LocalTextMateGrammars.save(context,prior.joinToString(",","[","]"){it.raw})
        }
    }
}
