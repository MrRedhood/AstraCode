package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolCapabilitiesTest {
    @Test fun bothLibraryAndNetworkPermissionAreNeededToRunSkillImportWithoutAsking() {
        val tool = ChatTool.IMPORT_SKILLS
        val enabled = setOf(tool)
        assertEquals(ToolAvailability.Approval, toolAvailability(tool, enabled,
            ChatPermissions(AccessLevel.CUSTOM, setOf(Grant.LIBRARY))))
        assertEquals(ToolAvailability.Approval, toolAvailability(tool, enabled,
            ChatPermissions(AccessLevel.CUSTOM, setOf(Grant.WEB))))
        assertEquals(ToolAvailability.Allowed, toolAvailability(tool, enabled,
            ChatPermissions(AccessLevel.CUSTOM, setOf(Grant.LIBRARY, Grant.WEB))))
    }

    @Test fun disabledAndUntrustedRecipeToolsNeverBecomeImplicitlyAllowed() {
        val full = ChatPermissions(AccessLevel.FULL)
        assertEquals(ToolAvailability.Disabled, toolAvailability(ChatTool.WRITE, emptySet(), full))
        assertEquals(ToolAvailability.Approval, toolAvailability(ChatTool.WRITE, setOf(ChatTool.WRITE), full, false))
    }
}
