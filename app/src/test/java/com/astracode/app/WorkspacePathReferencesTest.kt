package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class WorkspacePathReferencesTest {
    @Test fun nestedFolderMoveRewritesExactSegmentsAndRetainsMruOrder(){
        val previous=listOf("src2/Keep.kt","src/nested/A.kt","new/nested/A.kt","src/B.kt","src-old/Keep.kt")
        val updated=reconcileRecentWorkspacePaths(previous){movedWorkspacePath(it,"src","new")}
        assertEquals(listOf("src2/Keep.kt","new/nested/A.kt","new/B.kt","src-old/Keep.kt"),updated)
        assertEquals("new",movedWorkspacePath("src","src","new"))
        assertEquals("src2",movedWorkspacePath("src2","src","new"))
    }

    @Test fun missingDestinationWithOpenTabBlocksPathCollisionBeforeRelocation(){
        val open=listOf("stale/nested/A.kt","renamed.kt","stale2/A.kt")
        assertTrue(openWorkspacePathCollision(open,"renamed.kt",false))
        assertTrue(openWorkspacePathCollision(open,"stale",true))
        assertFalse(openWorkspacePathCollision(open,"stale",false))
        assertFalse(openWorkspacePathCollision(open,"stale3",true))
    }

    @Test fun trashOfFileOrDirectoryOnlyPrunesRetiredReferences(){
        val paths=listOf("src/A.kt","src/A.kt.backup","src/nested/B.kt","src2/A.kt","src-old/A.kt")
        assertEquals(paths.drop(1),reconcileRecentWorkspacePaths(paths){it.takeUnless{p->retiredWorkspacePath(p,"src/A.kt",false)}})
        assertEquals(listOf("src2/A.kt","src-old/A.kt"),
            reconcileRecentWorkspacePaths(paths){it.takeUnless{p->retiredWorkspacePath(p,"src",true)}})
        assertFalse(retiredWorkspacePath("src2","src",true))
    }
}
