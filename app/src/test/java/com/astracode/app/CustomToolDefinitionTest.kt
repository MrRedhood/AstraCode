package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class CustomToolDefinitionTest {
    @Test fun exactTypedArgumentsCompileOnlyUnderlyingAllowedTool() {
        val tool=CustomToolDefinition("readSource","Read an explicit file",listOf(CustomParameter("path",CustomParameterType.STRING)),
            ChatTool.READ,"{{path}}")
        assertEquals(ToolCall(ChatTool.READ,"src/Main.kt"),tool.expand("""{"path":"src/Main.kt"}"""))
        assertEquals(tool,CustomToolDefinition.decode(tool.encode()))
        assertTrue(runCatching { tool.expand("""{"path":42}""") }.isFailure)
        assertTrue(runCatching { tool.expand("""{"path":"x","other":true}""") }.isFailure)
        assertTrue(runCatching { tool.expand("""{"path":"one","path":"two"}""") }.isFailure)
        assertTrue(runCatching { tool.copy(operation=ChatTool.TERMINAL).validate() }.isFailure)
        assertTrue(runCatching { tool.copy(inputTemplate="{{unknown}}").validate() }.isFailure)
    }
    @Test fun valuesAreLiteralNotRecursivelyInterpolatedAndNoSchemaCoercion() {
        val tool=CustomToolDefinition("writeReport","Write report",listOf(CustomParameter("count",CustomParameterType.INTEGER),
            CustomParameter("ok",CustomParameterType.BOOLEAN),CustomParameter("body",CustomParameterType.STRING)),
            ChatTool.WRITE,"report.txt","Count {{count}} / {{ok}}\n{{body}}")
        val action=tool.expand("""{"count":12,"ok":true,"body":"{{count}} literal"}""")
        assertEquals(ToolCall(ChatTool.WRITE,"report.txt","Count 12 / true\n{{count}} literal"),action)
        assertTrue(runCatching { tool.expand("""{"count":12.5,"ok":true,"body":"x"}""") }.isFailure)
        assertTrue(runCatching { tool.expand("""{"count":12,"ok":"true","body":"x"}""") }.isFailure)
    }
}
