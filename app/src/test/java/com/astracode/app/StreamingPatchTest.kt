package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class StreamingPatchTest {
    @Test fun separatesMetadataAndHunksFromSourceLineChanges() {
        assertEquals(PatchLineKind.Header, patchLineKind("--- a/path.kt"))
        assertEquals(PatchLineKind.Header, patchLineKind("+++ b/path.kt"))
        assertEquals(PatchLineKind.Hunk, patchLineKind("@@ -1,2 +1,2 @@"))
        assertEquals(PatchLineKind.Added, patchLineKind("+val a = 3"))
        assertEquals(PatchLineKind.Removed, patchLineKind("-val a = 1"))
        assertEquals(PatchLineKind.Context, patchLineKind(" context"))
        assertTrue(isPatchFence("DIFF"))
        assertFalse(isPatchFence("shell"))
    }
}
