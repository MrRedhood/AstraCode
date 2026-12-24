package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class BatchRenamePreviewTest{
    @Test fun exactPrefixWithinExistingParentAndProtectedCollisionGuard(){
        assertEquals(listOf("a/Main.kt" to "a/v2_Main.kt","b/Main.kt" to "b/v2_Main.kt"),
            reviewBatchPrefixRename(setOf("a/Main.kt","b/Main.kt"),"v2_"))
        assertThrows(IllegalArgumentException::class.java){reviewBatchPrefixRename(setOf("x.kt"),"../")}
        assertThrows(IllegalArgumentException::class.java){reviewBatchPrefixRename(setOf("a.kt","v2_a.kt"),"v2_")}
        assertThrows(IllegalArgumentException::class.java){reviewBatchPrefixRename(setOf("key.jks"),"x_")}
    }
}
