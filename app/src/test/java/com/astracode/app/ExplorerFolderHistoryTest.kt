package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ExplorerFolderHistoryTest {
    @Test fun backForwardAndNewFolderReplaceForwardBranchButKeepRecents(){
        val visited=ExplorerFolderHistory().visit("").visit("src").visit("src/main").visit("docs")
        assertEquals(2,visited.backIndex("docs"))
        assertNull(visited.forwardIndex("docs"))
        val back=transitionFolderHistory(visited,"src/main",FolderHistoryIntent(visited,2,"src/main"))
        assertEquals(2,back.cursor)
        assertEquals(visited.entries,back.entries)
        assertEquals(3,back.forwardIndex("src/main"))
        assertEquals("src/main",back.recent.first())
        val forward=transitionFolderHistory(back,"docs",FolderHistoryIntent(back,3,"docs"))
        assertEquals(3,forward.cursor)
        val again=forward.jump(2,"src/main")
        val branch=again.visit("assets")
        assertEquals(listOf("","src","src/main","assets"),branch.entries)
        assertTrue("docs" in branch.recent)
        assertNull(branch.forwardIndex("assets"))
    }

    @Test fun repeatedVisitsDoNotDuplicateAdjacentOrRecordProtectedLocations(){
        val original=ExplorerFolderHistory().visit("").visit("a").visit("b").visit("a").visit("a")
        assertEquals(listOf("","a","b","a"),original.entries)
        assertEquals(listOf("a","b",""),original.recent)
        assertEquals(original,original.visit("secrets"))
        assertEquals(original,original.visit("../escape"))
        assertEquals(original.cursor,original.backIndex("secrets"))
        assertNull(original.forwardIndex("secrets"))
        val removed=original.forget("b","a")
        assertEquals(listOf("","a"),removed.entries)
        assertEquals(1,removed.cursor)
        assertEquals(listOf("a",""),removed.recent)
        assertTrue(runCatching{removed.forget("a","a")}.isFailure)
    }

    @Test fun staleIntentIsNeverAppliedToChangedSavedTimeline(){
        val old=ExplorerFolderHistory().visit("").visit("src").visit("docs")
        val stale=FolderHistoryIntent(old,1,"src")
        val changed=old.visit("other")
        val result=transitionFolderHistory(changed,"src",stale)
        assertEquals(listOf("","src","docs","other","src"),result.entries)
        assertEquals(result.entries.lastIndex,result.cursor)
        assertEquals("src",result.recent.first())
    }

    @Test fun boundedHistoryAndRecentAreIndependent(){
        var history=ExplorerFolderHistory()
        repeat(100){history=history.visit("folder-$it")}
        assertEquals(40,history.entries.size)
        assertEquals("folder-60",history.entries.first())
        assertEquals(39,history.cursor)
        assertEquals(24,history.recent.size)
        assertEquals("folder-99",history.recent.first())
        assertEquals("folder-76",history.recent.last())
    }
}
