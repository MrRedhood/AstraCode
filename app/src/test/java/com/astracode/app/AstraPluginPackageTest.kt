package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AstraPluginPackageTest {
    private fun manifest(id:String,version:String="1.0.0",dependencies:Map<String,String> = emptyMap()) =
        AstraPluginPackage(id,PluginVersion.parse(version),"Fixture plugin",dependencies,listOf(
            CustomToolDefinition("read","Read file",listOf(CustomParameter("path",CustomParameterType.STRING)),ChatTool.READ,"{{path}}")))

    @Test fun stableVersionRulesAndStrictPackageSchema() {
        assertTrue(pluginVersionMatches(PluginVersion.parse("1.4.0"),"^1.2.3"))
        assertFalse(pluginVersionMatches(PluginVersion.parse("2.0.0"),"^1.2.3"))
        assertFalse(pluginVersionMatches(PluginVersion.parse("0.3.0"),"^0.2.0"))
        assertTrue(pluginVersionMatches(PluginVersion.parse("0.2.5"),"^0.2.0"))
        assertFalse(pluginVersionMatches(PluginVersion.parse("0.0.4"),"^0.0.3"))
        val sample=manifest("core")
        assertEquals(sample,AstraPluginPackage.decode(sample.encode()))
        assertEquals("core_read",sample.toolDefinitions(false).single().id)
        assertTrue(runCatching { AstraPluginPackage.decode(sample.encode().replace("\"enabled\": false","\"enabled\": true")) }.isFailure)
        assertTrue(runCatching { AstraPluginPackage.decode(sample.encode().replace("\"READ\"","\"TERMINAL\"")) }.isFailure)
    }
    @Test fun missingVersionCycleCollisionAndDependentDisableAreBlocked() {
        val base=manifest("core")
        val child=manifest("child",dependencies=mapOf("core" to "^1.0.0"))
        assertTrue(runCatching { installPluginCandidate(emptyMap(),child,emptySet()) }.isFailure)
        var graph=installPluginCandidate(emptyMap(),base,emptySet())
        graph=installPluginCandidate(graph,child,emptySet())
        assertFalse(graph.getValue("child").enabled)
        assertTrue(runCatching { validatePluginGraph(graph+("child" to InstalledAstraPlugin(child,true)),emptySet()) }.isFailure)
        val enabled=graph+("core" to InstalledAstraPlugin(base,true))+("child" to InstalledAstraPlugin(child,true))
        validatePluginGraph(enabled,emptySet())
        assertTrue(runCatching { validatePluginGraph(enabled-"core",emptySet()) }.isFailure)
        assertTrue(runCatching { installPluginCandidate(graph,manifest("core","2.0.0"),emptySet()) }.isFailure)
        assertTrue(runCatching { installPluginCandidate(graph,manifest("core","1.1.0",mapOf("child" to "1.0.0")),emptySet()) }.isFailure)
        assertTrue(runCatching { validatePluginGraph(graph,setOf("core_read")) }.isFailure)
        assertTrue(runCatching { installPluginCandidate(graph,base,emptySet()) }.isFailure)
    }
}
