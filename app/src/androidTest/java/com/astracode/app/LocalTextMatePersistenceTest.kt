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
            prior.forEach{LocalTextMateGrammars.save(context,it.raw)}
        }
    }
}
