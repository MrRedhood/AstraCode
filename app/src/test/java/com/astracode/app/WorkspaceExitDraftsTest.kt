package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceExitDraftsTest{
    private val drafts=listOf(ExitDraft("A.txt","alpha"),ExitDraft("dir/B.txt","beta"),ExitDraft("C.txt","gamma"))
    private val texts=drafts.associate{it.path to it.text}

    @Test fun savesEveryExactDraftAndStopsOnSaveFailure()=runBlocking{
        val saved=mutableListOf<ExitDraft>()
        assertNull(saveWorkspaceExitDrafts(drafts,{true},texts::get){saved+=it;null})
        assertEquals(drafts,saved)
        saved.clear()
        assertEquals("Could not finish saving B.txt: conflict",
            saveWorkspaceExitDrafts(drafts,{true},texts::get){saved+=it;if(it.path=="dir/B.txt")"conflict" else null})
        assertEquals(drafts.take(2),saved)
    }

    @Test fun staleWorkspaceOrDraftCannotSaveAnotherFile()=runBlocking{
        val saved=mutableListOf<ExitDraft>()
        var current=true
        assertEquals("Workspace changed; the app was not closed.",
            saveWorkspaceExitDrafts(drafts,{current},texts::get){saved+=it;current=false;null})
        assertEquals(listOf(drafts.first()),saved)
        saved.clear()
        assertEquals("An open draft changed; review it before closing.",
            saveWorkspaceExitDrafts(drafts,{true},{"different"}){saved+=it;null})
        assertEquals(emptyList<ExitDraft>(),saved)
    }
}
