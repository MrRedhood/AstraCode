package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalSyntaxGrammarPersistenceTest {
    @Test fun appPrivateSettingsReloadAndHighlightWithoutNetwork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snapshot = LocalSyntaxGrammars.encoded()
        try {
            LocalSyntaxGrammars.save(context, """[{"name":"Fixture","profile":"C_LIKE","extensions":["fixture"],"keywords":["entity"]}]""")
            LocalSyntaxGrammars.installForTest(emptyList()) // simulate discarding in-memory state
            assertNull(detectSyntaxLanguage("file.fixture"))
            LocalSyntaxGrammars.load(context)
            assertEquals("Fixture", detectSyntaxLanguage("file.fixture")?.name)
            val spans = findSyntaxHighlightSpans("entity Demo", "file.fixture")
            assertTrue(spans.any { it.start == 0 && it.end == 6 && it.style.color == SyntaxPalette.Keyword })
        } finally { LocalSyntaxGrammars.save(context, snapshot) }
    }
}
