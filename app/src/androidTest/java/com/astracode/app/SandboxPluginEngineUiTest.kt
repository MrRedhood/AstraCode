package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.javascriptengine.JavaScriptSandbox
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.Test

class SandboxPluginEngineUiTest{
    @Test fun actualIsolatedComputeUsesTypedArgumentsWithoutHostApisWhenSupported(){
        assumeTrue("Device WebView does not expose isolated JavaScript engine",JavaScriptSandbox.isSupported())
        val context=ApplicationProvider.getApplicationContext<Context>()
        val connection=JavaScriptSandbox.createConnectedInstanceAsync(context)
        val capable=connection.get(10,java.util.concurrent.TimeUnit.SECONDS).use{
            it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION) &&
                it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)
        }
        assumeTrue("Device WebView lacks required isolation resource limits",capable)
        runBlocking{
            val action=pluginSandboxSample().toolDefinitions(true).single().expand("""{"left":20,"right":22}""")
            assertEquals("42",SnippetSandbox.evaluate(context,action.input))
            val tool=CustomToolDefinition("echo","Echo text",listOf(CustomParameter("text",CustomParameterType.STRING)),ChatTool.SANDBOX,"return args.text;")
            val text="\"; throw new Error('escaped'); //"
            assertEquals(text,SnippetSandbox.evaluate(context,tool.expand(JSONObject().put("text",text).toString()).input))
            val probe=CustomToolDefinition("probe","Inspect isolated capabilities",emptyList(),ChatTool.SANDBOX,"return [typeof document, typeof fetch, typeof require].join(',');")
            assertEquals("undefined,undefined,undefined",SnippetSandbox.evaluate(context,probe.expand("{}").input))
        }
    }
}
