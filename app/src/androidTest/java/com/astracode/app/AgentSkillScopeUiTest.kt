package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.DeveloperExtensions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AgentSkillScopeUiTest {
    @Test fun evenFullAccessCannotReadASkillOutsideWorkspaceSelection() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shelf = ExtensionShelf(context, UUID.randomUUID().toString())
        val skill = DeveloperExtensions.bundled.first { it.skill != null }
        val session = ToolSession(setOf(ChatTool.SKILL,ChatTool.CATALOG),"Test",
            ChatAccess(null,"workspace",{ error("unexpected host tool") },{},shelf = shelf),
            approve = { _, _, _ -> error("Unexpected gate with configured full access") }, record = {},
            permissions = ChatPermissions(AccessLevel.FULL), progress = {})
        try {
            shelf.setProjectSkills(emptySet())
            val denied = requireNotNull(session.run(ToolCall(ChatTool.SKILL,skill.id)))
            assertFalse(denied.ok)
            assertFalse(denied.text.contains(requireNotNull(skill.skill)))
            assertFalse(requireNotNull(session.run(ToolCall(ChatTool.CATALOG,"all"))).text.contains(skill.id))
            shelf.setProjectSkills(setOf(skill.id))
            assertTrue(requireNotNull(session.run(ToolCall(ChatTool.SKILL,skill.id))).ok)
            assertTrue(requireNotNull(session.run(ToolCall(ChatTool.CATALOG,"all"))).text.contains(skill.id))
            shelf.setProjectSkills(emptySet())
            assertFalse(requireNotNull(session.run(ToolCall(ChatTool.SKILL,skill.id))).ok)
        } finally {
            shelf.setProjectSkills(null)
        }
    }
}
