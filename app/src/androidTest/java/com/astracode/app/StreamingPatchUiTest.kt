package com.astracode.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class StreamingPatchUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun newTokensUpdateAVisibleReadOnlyPatch() {
        val typing = ReplyTyping()
        fun feed(tokens: String) {
            compose.runOnIdle {
                val blocks = responseBlocks(previewMarkdown(tokens))
                typing.blocks = blocks
                typing.shown = blocks.sumOf { it.text.length }
            }
        }
        compose.setContent {
            AstraCodeTheme { TypedBody(typing) }
        }
        val fence = "```diff\n"
        feed(fence + "-old")
        compose.onNodeWithText("Live proposed patch").assertIsDisplayed()
        compose.onNodeWithText("-old").assertIsDisplayed()
        feed(fence + "-old\n+new")
        compose.onNodeWithText("+new").assertIsDisplayed()
        compose.onNodeWithText("Preview only · not applied by this view").assertIsDisplayed()
        compose.onNodeWithText("Review command").assertDoesNotExist()
    }

    @Test fun aLongLiveCodeFenceRemainsCodeAndClosedFenceDoesNotLeakIntoProse(){
        val code="echo example\n".repeat(5_000)
        val live=boundedLiveReplyBlocks("```bash\n"+code,limit=256)
        assertEquals("bash",live.single().language)
        assertTrue(live.single().text.text.endsWith("echo example"))
        val finished=boundedLiveReplyBlocks("````bash\n"+code+"\n````\n\nAfter the code.",limit=256)
        assertEquals("bash",finished.first().language)
        assertNull(finished.last().language)
        assertEquals("After the code.",finished.last().text.text)
    }

    @Test fun liveTableUsesTheSameEnclosureBeforeCompletion(){
        val typing=ReplyTyping()
        compose.setContent{AstraCodeTheme{TypedBody(typing)}}
        compose.runOnIdle{
            typing.blocks=responseBlocks("| Name | Value |\n| --- | --- |\n| Item | 7 |")
        }
        compose.onNodeWithTag("chat-table-card").assertIsDisplayed()
            .assertTextContains("Item",substring=true)
    }
}
