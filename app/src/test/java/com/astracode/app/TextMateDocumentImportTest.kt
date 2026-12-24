package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class TextMateDocumentImportTest{
    private val host="""{"scopeName":"text.phone","patterns":[{"name":"meta.embedded","begin":"<code>","end":"</code>","patterns":[{"include":"source.phone-expression"}]}]}"""
    private val dependency="""{"scopeName":"source.phone-expression","patterns":[{"name":"keyword.phone","match":"let"}]}"""

    @Test fun individualMissingAssociationsRequireExplicitDecisionAndProduceActualBundle(){
        val prior=LocalTextMateGrammars.current()
        try{
            val members=listOf(parseTextMateDocument(host),parseTextMateDocument(dependency))
            assertNull(members[0].declaredExtensions)
            assertNull(members[1].declaredExtensions)
            assertTrue(runCatching{assembleTextMateDocuments(members,mapOf("text.phone" to listOf("tpl")))}.isFailure)
            val draft=assembleTextMateDocuments(members,mapOf("text.phone" to textMateDocumentSuffixes(".PHONE, phone.tpl"),
                "source.phone-expression" to emptyList()))
            assertEquals(listOf("text.phone · phone, phone.tpl","source.phone-expression · Embedded grammar only"),draft.descriptions)
            assertEquals(prior,LocalTextMateGrammars.current()) // assembly never installs
            val parsed=LocalTextMateGrammars.parseBundle(draft.json)
            LocalTextMateGrammars.installForTest(parsed)
            assertNull(LocalTextMateGrammars.match("demo.phone-expression"))
            assertTrue(findSyntaxHighlightSpans("<code>let</code>","demo.phone.tpl")
                .any{it.start==6&&it.end==9&&it.style.color==SyntaxPalette.Keyword})
        }finally{LocalTextMateGrammars.installForTest(prior)}
    }

    @Test fun invalidOrAmbiguousSelectionsCannotAssembleAndValidationStillRejectsUnsafeRegex(){
        val prior=LocalTextMateGrammars.current()
        val a=parseTextMateDocument(host)
        val b=parseTextMateDocument(dependency)
        assertTrue(runCatching{parseTextMateDocument("[$host]")}.isFailure)
        assertTrue(runCatching{parseTextMateDocument("""{"patterns":[]}""")}.isFailure)
        assertTrue(runCatching{parseTextMateDocument(host.replace("\"patterns\"","\"fileTypes\":\"wrong\",\"patterns\""))}.isFailure)
        assertTrue(runCatching{textMateDocumentSuffixes("a,.A")}.isFailure)
        assertTrue(runCatching{checkedTextMateDocuments(listOf(a,a))}.isFailure)
        assertTrue(runCatching{checkedTextMateDocuments((1..7).map{parseTextMateDocument(dependency.replace("source.phone-expression","source.phone$it"))})}.isFailure)
        assertTrue(runCatching{assembleTextMateDocuments(listOf(a,b),mapOf(a.scope to listOf("tpl"),b.scope to listOf("TPL")))}.isFailure)
        val large=host.replace("\"patterns\"","\"comment\":\"" + "é".repeat(17_000)+"\",\"patterns\"")
        assertTrue(runCatching{parseTextMateDocument(large)}.isFailure)
        val declared=parseTextMateDocument(dependency.replace("\"patterns\"","\"fileTypes\":[],\"patterns\""))
        assertEquals(emptyList<String>(),declared.declaredExtensions)
        assertTrue(runCatching{assembleTextMateDocuments(listOf(a,declared),mapOf(a.scope to listOf("tpl"),declared.scope to listOf("override")))}.isFailure)
        val unsafe=parseTextMateDocument(dependency.replace("\"let\"","\"(a+)+$\""))
        val draft=assembleTextMateDocuments(listOf(a,unsafe),mapOf(a.scope to listOf("tpl"),unsafe.scope to emptyList()))
        assertTrue(runCatching{LocalTextMateGrammars.parseBundle(draft.json)}.isFailure)
        assertEquals(prior,LocalTextMateGrammars.current())
    }
}
