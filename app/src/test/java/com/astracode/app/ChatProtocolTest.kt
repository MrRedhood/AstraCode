package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ChatProtocolTest {
    private val source = """plugins {
    id("com.android.application") version "8.2.0" apply false
    kotlin("android") version "1.9.0" apply false
}
"""
    private val create = "ASTRA_TOOL " + JSONObject().put("name","CREATE")
        .put("input","build.gradle.kts").put("replacement",source)
    private val list = """ASTRA_TOOL {"name":"LIST","input":""}"""
    private val intro = "I am continuing to set up the files for your Android weather app. Let's create the remaining necessary configuration and source files."

    @Test fun geminiWeatherAppCreatesBuildScriptAndReturnsActualListings() {
        val root = Files.createTempDirectory("weather")
        val actions = mutableListOf<MessageActivity>()
        try {
            FileManagementSystem(root).use { storage ->
                storage.createDirectory("app")
                storage.writeText("app/Weather.kt","class Weather")
                val access = ChatAccess(null, root.toString(), { call ->
                    if (call.tool == ChatTool.LIST) storage.listDirectory(call.input).joinToString { it.path }
                    else changeChatFile(storage,call)
                },{})
                val enabled = setOf(ChatTool.LIST, ChatTool.CREATE)
                var step = 0
                val answer = runBlocking {
                    toolTurn("Complete creation of this app",enabled,"Google Gemini",access,
                        {_,_,_ -> error("Full Access asked again")},{actions += it},
                        permissions = ChatPermissions(AccessLevel.FULL)) { prompt ->
                        when (++step) {
                            1 -> "Let's check the current workspace files to see what has already been created for your Android weather app.\n\n$list"
                            2 -> {
                                assertTrue(prompt.contains("app"))
                                "$intro\n\n$create"
                            }
                            3 -> {
                                assertTrue(prompt.contains("Created build.gradle.kts"))
                                "Let's check the contents of the `app` directory to see what files are already in your project.\n\nASTRA_TOOL {\"name\":\"LIST\",\"input\":\"app\"}"
                            }
                            4 -> {
                                assertTrue(prompt.contains("app/Weather.kt"))
                                "## Changes\n- Created the build script."
                            }
                            else -> error("Unexpected tool request")
                        }
                    }
                }
                assertEquals(source,storage.readText("build.gradle.kts").text)
                assertEquals(listOf(ActivityKind.LIST, ActivityKind.CREATED, ActivityKind.LIST),actions.map { it.kind })
                assertTrue(actions.all { it.succeeded })
                assertFalse(answer.contains("ASTRA_TOOL"))
                assertTrue(answer.startsWith("## Changes"))
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun framingAndStreamingDoNotExposeJson() {
        for (reply in listOf("$intro $create","$intro\n```json\n$create\n```",
            create.replace("TOOL ","TOOL\n"),create.replace("TOOL ","TOOL   "),
            "ASTRA_TOOL\n```json\n" + create.substringAfter("TOOL ") + "\n```")) {
            assertEquals(ToolCall(ChatTool.CREATE,"build.gradle.kts",source),ToolCall.parse(reply))
            assertFalse(ChatProtocol.visible(reply,false).contains("replacement"))
        }
        for (n in 1..create.length) {
            val shown = previewMarkdown("$intro\n\n" + create.take(n))
            assertFalse(shown.contains("ASTRA_") || shown.contains("replacement"))
        }
        val big = "x".repeat(8192)
        assertEquals(big,ToolCall.parse("ASTRA_TOOL " + JSONObject().put("name","CREATE")
            .put("input","app/src/Main.kt").put("replacement",big))?.replacement)
    }

    @Test fun unsafeOrAmbiguousRequestsAreNeverExecuted() {
        for (reply in listOf("$create\n$list","$create trailing", "Example:\n$create",
            "Do not run this.\n$create","> $list","$intro\nASTRA_TOOL {","$intro\nASTRA_TOOL {\"name\":\"TERMINAL\",\"input\":\"pwd\"}",
            "```kotlin\n$list\n```")) assertNull(reply, ToolCall.parse(reply))
        runBlocking {
            var approvals = 0
            val host = ChatAccess(null,"root",{ error("Unapproved operation") },{})
            val enabled = setOf(ChatTool.CREATE)
            toolTurn("create", enabled,"Gemini",host,{_,_,_ -> approvals++; false},{fail()}) { "$intro\n$create" }
            assertEquals(1,approvals)
            toolTurn("create", emptySet(),"Gemini",host,{_,_,_ -> error("Disabled tool")},{fail()},
                permissions = ChatPermissions(AccessLevel.FULL)) { "$intro\n$create" }
            var count = 0
            val result = toolTurn("create",enabled,"Gemini",host,{_,_,_ -> error("Partial call")},{fail()}) {
                if (++count == 1) "$intro\nASTRA_TOOL {" else {
                    assertTrue(it.contains("No action executed"))
                    "I need more information."
                }
            }
            assertEquals(2,count)
            assertFalse(result.contains("ASTRA_TOOL"))
        }
    }
}
