package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BotSuggestionsTest {
    @Test fun failuresTakePriorityWithoutInterruptingBusyWork() {
        assertEquals(BotSuggestion.ReviewFailedAction,suggestAstraBotAction(false,true,true,true,true))
        assertNull(suggestAstraBotAction(true,true,true,true,true))
    }

    @Test fun editorSuggestionNeverReplacesAnExistingDraft() {
        assertEquals(BotSuggestion.DraftFileReview,suggestAstraBotAction(false,false,true,true,true))
        assertEquals(BotSuggestion.OpenProjectTasks,suggestAstraBotAction(false,false,true,false,true))
        assertNull(suggestAstraBotAction(false,false,false,true,false))
    }
}
