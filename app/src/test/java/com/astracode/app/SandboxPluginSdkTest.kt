package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class SandboxPluginSdkTest{
    @Test fun formatTwoIsRequiredAndNamespacedSandboxToolCompilesTypedData(){
        val plugin=pluginSandboxSample()
        assertTrue(plugin.encode().contains("astra-plugin-2"))
        assertEquals(plugin,AstraPluginPackage.decode(plugin.encode()))
        assertTrue(runCatching{AstraPluginPackage.decode(plugin.encode().replace("astra-plugin-2","astra-plugin-1"))}.isFailure)
        val tool=plugin.toolDefinitions(true).single()
        val action=tool.expand("""{"left":20,"right":22}""")
        assertEquals(ChatTool.SANDBOX,action.tool)
        assertTrue(action.input.contains("Object.freeze(JSON.parse("))
        assertTrue(action.input.contains("return String(args.left + args.right)"))
        assertTrue(runCatching{tool.expand("""{"left":"20","right":22}""")}.isFailure)
        assertTrue(runCatching{tool.expand("""{"left":20,"right":22,"extra":1}""")}.isFailure)
    }
    @Test fun typedArgumentNeverSubstitutedIntoCodeTemplate(){
        val tool=CustomToolDefinition("echo","Echo typed text",listOf(CustomParameter("text",CustomParameterType.STRING)),
            ChatTool.SANDBOX,"return args.text;")
        val payload="\"; throw new Error('escaped'); //"
        val action=tool.expand(JSONObject().put("text",payload).toString())
        assertTrue(action.input.endsWith("\nreturn args.text;\n})()"))
        assertTrue(action.input.contains("JSON.parse("))
        assertTrue(action.replacement.isEmpty())
    }
}
