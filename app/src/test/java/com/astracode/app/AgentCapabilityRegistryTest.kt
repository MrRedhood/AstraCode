package com.astracode.app

import com.astracode.connectors.DeveloperExtension
import org.junit.Assert.*
import org.junit.Test

class AgentCapabilityRegistryTest {
    @Test fun fullPermissionsCannotReadUnselectedSkillOrRunDisabledAgent() {
        val local = DeveloperExtension("Local", "1", "abcdef123", skill = "# Local document")
        val foreign = DeveloperExtension("Private", "1", "abc999", skill = "# Other document")
        val selected = listOf(local)
        assertEquals(local,resolveSelectedSkill(selected,local.id))
        assertNull(resolveSelectedSkill(selected,foreign.name))
        val recipe = AgentRecipe("Read guide","Review selected guide","SKILL {input}")
        val all = ChatPermissions(AccessLevel.FULL)
        assertEquals(ToolAvailability.Disabled,agentToolCapabilities(recipe, "Private", setOf(ChatTool.AGENT,ChatTool.SKILL), all,true,selected).single().availability)
        assertEquals(ToolAvailability.Disabled,agentToolCapabilities(recipe, "Local", setOf(ChatTool.SKILL), all,true,selected).single().availability)
        assertEquals(ToolAvailability.Approval,agentToolCapabilities(recipe, "Local", setOf(ChatTool.AGENT,ChatTool.SKILL), all,false,selected).single().availability)
        assertEquals(ToolAvailability.Allowed,agentToolCapabilities(recipe, "Local", setOf(ChatTool.AGENT,ChatTool.SKILL), all,true,selected).single().availability)
    }
}
