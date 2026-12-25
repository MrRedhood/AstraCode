package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ChatProjectScopeTest {
    private fun host(workspace:String?,directory:String="same-directory",open:()->Unit={}):ChatAccess=
        ChatAccess(null,directory,{error("No tool should execute")},open,workspaceId=workspace)

    @Test fun foreignWorkspaceCannotBindEvenWhenDirectoryMatches(){
        val foreign=host("project-b")
        assertNull(bindChatProjectAccess("project-a",foreign))
        val correct=host("project-a")
        assertSame(correct,bindChatProjectAccess("project-a",correct))
        assertNull(currentChatProjectAccess("project-a","project-a",correct,foreign))
        assertNull(currentChatProjectAccess("project-a","project-b",correct,correct))
        assertNull(currentChatProjectAccess("project-a","project-a",correct,host("project-a","replacement")))
    }

    @Test fun oldCallbackResolvesOnlyTheCurrentHandlerForTheSameExactWorkspace(){
        var oldCalls=0
        var newCalls=0
        val rendered=host("project-a",open={oldCalls++})
        val live=host("project-a",open={newCalls++})
        currentChatProjectAccess("project-a","project-a",rendered,live)?.openTerminal?.invoke()
        assertEquals(0,oldCalls)
        assertEquals(1,newCalls)
    }

    @Test fun deliberatelyUntaggedLocalFixturesStillWorkButCannotCrossWorkspaceSwitch(){
        val fixture=host(null)
        assertSame(fixture,bindChatProjectAccess("fixture",fixture))
        assertSame(fixture,currentChatProjectAccess("fixture","fixture",fixture,fixture))
        assertNull(currentChatProjectAccess("fixture","other",fixture,fixture))
        assertNull(currentChatProjectAccess("fixture","fixture",fixture,host("fixture")))
    }
}
