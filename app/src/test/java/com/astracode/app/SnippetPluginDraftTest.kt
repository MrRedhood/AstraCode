package com.astracode.app

import com.astracode.connectors.DeveloperExtensions
import org.junit.Assert.*
import org.junit.Test

class SnippetPluginDraftTest {
    @Test fun theLocalGeneratorProducesARealLanguageScopedEditorSnippet() {
        val draft = SnippetPluginDraft.fromLocalRequest("Make a Kotlin JUnit test")
        assertEquals(SnippetTemplate.KotlinTest,draft.template)
        val extension = DeveloperExtensions.parse(draft.filename, draft.artifact().byteInputStream())
        val snippet = extension.snippets.single()
        assertTrue(snippet.matches("Sample.kt"))
        assertFalse(snippet.matches("Sample.css"))
        assertTrue(snippet.expand("").first.contains("@Test fun example"))
        assertNull(extension.skill)
    }

    @Test fun proposalsCanPickTemplatesButCannotInjectCodeOrCommands() {
        val safe = SnippetPluginDraft.fromProposal("""{"template":"CssGrid","title":"Page grid","prefix":"page-grid"}""")
        assertEquals("page-grid.code-snippets",safe.filename)
        assertTrue(runCatching { SnippetPluginDraft.fromProposal("""{"template":"CssGrid","title":"X","prefix":"ok","run":"anything"}""") }.isFailure)
        assertTrue(runCatching { SnippetPluginDraft.fromProposal("""{"template":"CssGrid","title":"X","prefix":"../bad"}""") }.isFailure)
        assertTrue(runCatching { SnippetPluginDraft.fromLocalRequest("fetch and run an executable") }.isFailure)
    }
}
