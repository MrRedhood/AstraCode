package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class LocalSyntaxGrammarsTest {
    @Test fun dataOnlyGrammarAndEditorHighlight() {
        val previous = LocalSyntaxGrammars.current()
        try {
            val data = """[{"name":"Example DSL","profile":"C_LIKE","extensions":["example","ex.dsl"],"keywords":["ENTITY","field"],"ignoreKeywordCase":true}]"""
            val grammars = LocalSyntaxGrammars.parse(data)
            LocalSyntaxGrammars.installForTest(grammars)
            assertEquals(grammars, LocalSyntaxGrammars.parse(LocalSyntaxGrammars.encoded()))
            assertEquals("Example DSL", detectSyntaxLanguage("src/test.ex.dsl")?.name)
            val source = "entity Thing // entity"
            val spans = findSyntaxHighlightSpans(source, "src/test.example")
            assertTrue(spans.any { it.start == 0 && it.end == 6 && it.style.color == SyntaxPalette.Keyword })
            assertTrue(spans.any { it.start == 13 && it.style.color == SyntaxPalette.Comment })
            assertNull(detectSyntaxLanguage("notes.notregistered"))
            assertTrue(findSyntaxHighlightSpans("entity", "notes.notregistered").isEmpty())
        } finally { LocalSyntaxGrammars.installForTest(previous) }
    }
    @Test fun refusesExecutableOrAmbiguousDefinitions() {
        val base = """{"name":"Example","profile":"C_LIKE","extensions":["zzx"],"keywords":["rule"]}"""
        listOf("[$base,$base]", """[{"name":"X","profile":"PLAIN","extensions":["zzx"],"keywords":["rule"]}]""",
            """[{"name":"X","profile":"C_LIKE","extensions":["zzx"],"keywords":[".*"]}]""",
            """[{"name":"X","profile":"C_LIKE","extensions":["zzx"],"keywords":["word"],"script":"run"}]""").forEach { raw ->
            assertTrue(runCatching { LocalSyntaxGrammars.parse(raw) }.isFailure)
        }
    }
    @Test fun strictDuplicateKeysAndLongestSuffix() {
        val previous = LocalSyntaxGrammars.current()
        try {
            val first = """{"name":"A","profile":"C_LIKE","extensions":["dsl"],"keywords":["one"]}"""
            val second = """{"name":"B","profile":"PYTHON","extensions":["custom.dsl"],"keywords":["two"]}"""
            LocalSyntaxGrammars.installForTest(LocalSyntaxGrammars.parse("[$first,$second]"))
            assertEquals("B", detectSyntaxLanguage("component.custom.dsl")?.name)
            assertEquals("A", detectSyntaxLanguage("component.dsl")?.name)
            assertTrue(runCatching { LocalSyntaxGrammars.parse("[$first,${second.replace("custom.dsl","DSL")}]") }.isFailure)
            val duplicated = """[{"name":"A","name":"B","profile":"C_LIKE","extensions":["dsl"],"keywords":["word"]}]"""
            assertTrue(runCatching { LocalSyntaxGrammars.parse(duplicated) }.isFailure)
        } finally { LocalSyntaxGrammars.installForTest(previous) }
    }
    @Test fun sqlAndLuaLexingFixes() {
        assertTrue(findSyntaxHighlightSpans("SELECT item", "x.sql").any { it.start == 0 && it.end == 6 && it.style.color == SyntaxPalette.Keyword })
        val lua = "--[[ first\nsecond ]]\nlocal value = 2"
        assertTrue(findSyntaxHighlightSpans(lua, "x.lua").any { it.start == 0 && it.end == lua.indexOf("]]") + 2 && it.style.color == SyntaxPalette.Comment })
        assertTrue(findSyntaxHighlightSpans("//abc", "x.json").none { it.style.color == SyntaxPalette.Comment })
    }
}
