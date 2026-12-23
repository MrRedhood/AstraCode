package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CustomToolScopeUiTest {
    @Test fun installedPackageDependencyAndToolSelectionAreActuallyEnforced()=runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val shelf=ExtensionShelf(context,UUID.randomUUID().toString())
        val base=pluginSdkSample()
        val child=AstraPluginPackage("child",PluginVersion(1,0,0),"Child fixture",mapOf(base.id to "^1.0.0"),base.tools)
        var calls=0
        val access=ChatAccess(null,"fixture",{ call->calls++;assertEquals(ToolCall(ChatTool.READ,"source.kt"),call);"observed" },{},shelf=shelf)
        try {
            assertTrue(runCatching { shelf.customTools.installPlugin(child) }.isFailure)
            shelf.customTools.installPlugin(base)
            shelf.customTools.installPlugin(child)
            assertNull(shelf.customTools.resolve("child_read"))
            assertTrue(runCatching { shelf.customTools.selectPlugin("child",true) }.isFailure)
            shelf.customTools.selectPlugin(base.id,true)
            shelf.customTools.selectPlugin("child",true)
            assertNotNull(shelf.customTools.resolve("child_read"))
            val session=ToolSession(setOf(ChatTool.AGENT,ChatTool.READ),"Fixture",access,{_,_,_->true},{},ChatPermissions(AccessLevel.FULL),{})
            val result=requireNotNull(session.run(ToolCall(ChatTool.AGENT,"custom:child_read","""{"path":"source.kt"}""")))
            assertTrue(result.ok)
            assertEquals(1,calls)
            assertTrue(runCatching { shelf.customTools.removePlugin(base.id) }.isFailure)
            assertTrue(runCatching { shelf.customTools.selectPlugin(base.id,false) }.isFailure)
        } finally { shelf.customTools.clearPlugins() }
    }

    @Test fun selectedCustomToolRequiresActualEnabledOperationAndExplicitReviewEvenFullAccess()=runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val shelf=ExtensionShelf(context,UUID.randomUUID().toString())
        val other=ExtensionShelf(context,UUID.randomUUID().toString())
        val id="readFixture"
        val definition=CustomToolDefinition(id,"Read one file",listOf(CustomParameter("path",CustomParameterType.STRING)),
            ChatTool.READ,"{{path}}")
        var calls=0
        var approvals=0
        val access=ChatAccess(null,"fixture",{ call ->
            calls++;assertEquals(ToolCall(ChatTool.READ,"sample.kt"),call)
            "safe contents"
        },{},shelf=shelf)
        fun session(enabled:Set<ChatTool>)=ToolSession(enabled,"Fixture",access,
            { _,_,_ -> approvals++;true },{},ChatPermissions(AccessLevel.FULL),{})
        try {
            shelf.customTools.create(definition)
            val call=ToolCall(ChatTool.AGENT,"custom:$id","""{"path":"sample.kt"}""")
            val allowed=setOf(ChatTool.AGENT,ChatTool.READ,ChatTool.CATALOG)
            assertFalse(requireNotNull(session(allowed).run(call)).ok)
            assertEquals(0,calls)
            assertEquals(0,approvals)
            shelf.customTools.select(id,true)
            assertNull(other.customTools.resolve(id))
            assertTrue(shelf.customTools.catalog("all").contains("custom:$id"))
            assertFalse(requireNotNull(session(setOf(ChatTool.AGENT)).run(call)).ok)
            assertEquals(0,approvals)
            val result=requireNotNull(session(allowed).run(call))
            assertTrue(result.ok)
            assertEquals("safe contents",result.text)
            assertEquals(1,calls)
            assertEquals(1,approvals)
            assertFalse(requireNotNull(session(setOf(ChatTool.READ)).run(call)).ok)
            assertEquals(1,calls)
        } finally { shelf.customTools.remove(id) }
    }
}
