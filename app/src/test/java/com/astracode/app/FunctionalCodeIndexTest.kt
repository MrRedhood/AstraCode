package com.astracode.app
import org.junit.Test
import org.junit.Assert.*

class FunctionalCodeIndexTest{
    @Test fun naturalLanguageConceptFindsCodeWithoutLiteralQuery(){
        val index=FunctionalCodeIndex(mapOf("src/A.kt" to "val p = context.getSharedPreferences(\"prefs\", 0)\nval store: SharedPreferences = p",
            "src/B.kt" to "val api = OkHttpClient()",
            "src/C.kt" to "fun f() = 1"))
        val matches=index.search("remember content after restart")
        assertEquals("src/A.kt",matches.first().path)
        assertTrue("persistent storage" in matches.first().concepts)
        assertTrue(2 in matches.first().evidenceLines)
        assertEquals("src/B.kt",index.search("request internet resources").first().path)
        assertTrue(index.search("unrelated numerical topology").isEmpty())
    }
    @Test fun accessibilityAndTestingFindDistinctEvidence(){
        val index=FunctionalCodeIndex(mapOf("src/Widget.kt" to "Text(contentDescription = \"Hi\")",
            "src/test/WidgetTest.kt" to "@Test fun succeeds(){ assertTrue(true) }"))
        assertEquals("src/Widget.kt",index.search("screen reader label").first().path)
        assertEquals("src/test/WidgetTest.kt",index.search("regression testing").first().path)
    }
}
