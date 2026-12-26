package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiPublicRefusalReply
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

    @Test fun reviewPagesPreserveExactWhitespaceAndUnicodeWithoutTruncation(){
        val bodies=listOf(
            "",
            "short exact request\r\n",
            "x".repeat(REVIEW_PAGE_CHARS-1)+"\uD83D\uDE80"+"\r\n"+"tail",
            "x".repeat(REVIEW_PAGE_CHARS-1)+"\r\n"+"tail",
            (0 until 6000).joinToString(""){"Line $it:  keep spacing\r\n"}+"\tFINAL\n",
            "Z".repeat(128*1024)+"end",
        )
        for(body in bodies){
            val pages=reviewBodyPages(body)
            assertTrue(pages.isNotEmpty())
            assertEquals(body,pages.joinToString(""))
            assertTrue(pages.all{it.length<=REVIEW_PAGE_CHARS})
            pages.zipWithNext().forEach{(before,after)->
                assertFalse(before.isEmpty()||after.isEmpty())
                assertFalse(before.last()=='\r'&&after.first()=='\n')
                assertFalse(Character.isHighSurrogate(before.last())&&Character.isLowSurrogate(after.first()))
            }
        }
    }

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

    @Test fun verifiedPublicRefusalBypassesToolParsingAndCorrectionEvenUnderFullAccess() = runBlocking {
        val validDirective="$intro\n\n$create"
        assertNotNull(ToolCall.parse(validDirective))
        val incompleteDirective="$intro\nASTRA_TOOL {"
        assertTrue(ChatProtocol.hasRequest(incompleteDirective))
        for(refusalText in listOf(validDirective,incompleteDirective)){
            var requests=0
            var effects=0
            var approvals=0
            val records=mutableListOf<MessageActivity>()
            val host=ChatAccess(null,"root",{effects++;"must not run"},{})
            val answer=displayPublicRefusal(mayDisplayPublicRefusal(true,null,false,true)) {
                toolTurn("A fixture question",setOf(ChatTool.CREATE),"OpenAI",host,
                    {_,_,_ -> approvals++;true},{records+=it},
                    permissions=ChatPermissions(AccessLevel.FULL)){
                    requests++
                    throw AiPublicRefusalReply(refusalText)
                }
            }
            assertEquals(refusalText,answer)
            assertEquals(1,requests)
            assertEquals(0,effects)
            assertEquals(0,approvals)
            assertTrue(records.isEmpty())
        }
    }

    @Test fun verifiedPublicRefusalCannotBecomeComparisonOrPlanReply() = runBlocking {
        assertTrue(mayDisplayPublicRefusal(true,null,false,true))
        val deniedModes=listOf(
            mayDisplayPublicRefusal(false,null,false,true),
            mayDisplayPublicRefusal(false,"Review agent",false,true),
            mayDisplayPublicRefusal(true,"Review agent",false,true),
            mayDisplayPublicRefusal(true,null,true,true),
            mayDisplayPublicRefusal(true,null,false,false)
        )
        assertTrue(deniedModes.none{it})
        for(allowed in deniedModes){
            val refusal=AiPublicRefusalReply("Provider declined.")
            var requests=0
            val observed=try{
                displayPublicRefusal(allowed){
                    val host=ChatAccess(null,"root",{error("Refusal tried to use a tool")},{})
                    toolTurn("A fixture question",setOf(ChatTool.CREATE),"OpenAI",host,
                        {_,_,_ -> error("Refusal asked for approval")},{fail("Refusal recorded an action")},
                        permissions=ChatPermissions(AccessLevel.FULL)){
                        requests++
                        throw refusal
                    }
                }
                null
            }catch(error:AiPublicRefusalReply){error}
            assertSame(refusal,observed)
            assertEquals(1,requests)
        }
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

    @Test fun liveMarkdownKeepsNestedFenceCodeOperatorsInsideTheirBox() {
        for(source in listOf(
            "````markdown\n```kt\nval multiply = *",
            "````markdown\r\n```kt\r\nval multiply = *",
            "~~~markdown\n```kt\nval multiply = *",
            "````markdown\n~~~kt\nval multiply = *",
        )) {
            val visible=previewMarkdown(source)
            assertEquals(source,visible)
            val block=responseBlocks(visible).single()
            assertEquals("markdown",block.language)
            assertTrue(block.text.text.endsWith("val multiply = *"))
            assertTrue(block.text.text.contains("kt"))
        }
        val outer="````markdown\n```kt\nval multiply = *\n```\n"
        // An ambiguous short closing prefix is held only until newline.
        // After newline the shorter fence is confirmed source, not a close.
        assertEquals(outer,previewMarkdown(outer+"```"))
        assertEquals(outer+"```\n",previewMarkdown(outer+"```\n"))
        assertEquals(outer+"~~",previewMarkdown(outer+"~~"))
        val completed=previewMarkdown(outer+"````\n\n## Final")
        val blocks=responseBlocks(completed)
        assertEquals("markdown",blocks.first().language)
        assertTrue(blocks.first().text.text.contains("val multiply = *"))
        assertNull(blocks.last().language)
        assertEquals("Final",blocks.last().text.text)
    }


    @Test fun duplicateDecodedToolFieldsNeverChooseAPathOrAction()=runBlocking{
        val malformed=listOf(
            """ASTRA_TOOL {"name":"READ","name":"DELETE","input":"Victim.kt"}""",
            """ASTRA_TOOL {"name":"WRITE","input":"Safe.kt","input":"Victim.kt","replacement":"unsafe"}""",
            """ASTRA_TOOL {"name":"CREATE","input":"New.kt","replacement":"safe","replacement":"unsafe"}""",
            """ASTRA_TOOL {"name":"READ","na\u006de":"DELETE","input":"Victim.kt"}""",
            """ASTRA_TOOL {"name":"WRITE","input":"Main.kt","replace\u006dent":"first","replacement":"second"}""",
            """ASTRA_TOOL {"name":"READ","input":"Main.kt",}""",
            """ASTRA_TOOL {'name':'DELETE','input':'Victim.kt'}"""
        )
        malformed.forEach{assertNull(it,ToolCall.parse(it))}
        val valid="""ASTRA_TOOL {"na\u006de":"CREA\u0054E","input":"src\/Main.kt","replacement":"Exact\n\uD83D\uDE00"}"""
        assertEquals(ToolCall(ChatTool.CREATE,"src/Main.kt","Exact\n😀"),ToolCall.parse(valid))
        val root=Files.createTempDirectory("ambiguous-tool-fields")
        try{
            FileManagementSystem(root).use{storage->
                storage.writeText("Victim.kt","Original")
                storage.writeText("Safe.kt","Safe original")
                var calls=0;var approvals=0;var effects=0
                val blocked=mutableListOf<MessageActivity>()
                val host=ChatAccess(null,root.toString(),{call->effects++;changeChatFile(storage,call)},{})
                val answer=toolTurn("Review existing sources.",setOf(ChatTool.READ,ChatTool.CREATE,ChatTool.WRITE,ChatTool.DELETE),
                    "Fixture",host,{_,_,_->approvals++;true},{error("Malformed request executed")},
                    permissions=ChatPermissions(AccessLevel.FULL),recordPolicy={blocked+=it}){
                    malformed[calls++]
                }
                assertTrue(answer.startsWith("**Action not run**"))
                assertEquals(3,calls);assertEquals(0,approvals);assertEquals(0,effects)
                assertEquals("Original",storage.readText("Victim.kt").text)
                assertEquals("Safe original",storage.readText("Safe.kt").text)
                assertFalse(Files.exists(root.resolve("New.kt")))
                assertEquals(com.astracode.connectors.ToolPolicyDecision.InvalidRequest,blocked.single().policyDecision)
            }
        }finally{root.toFile().deleteRecursively()}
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

    @Test fun sourceExamplesRemainVisibleFromFirstStreamChunkWithoutExecutionOrCorrection() = runBlocking {
        val examples = listOf(
            "```kotlin\nval sample = \"ASTRA_TOOL {literal}\"\n```",
            "```javascript\n// ASTRA_TOOL {literal}\n```",
            "~~~bash\nprintf 'ASTRA_TOOL {literal}'\n~~~",
            "````kotlin\r\n```\r\nval demo = \"ASTRA_TOOL {literal}\"\r\n````",
            "   ```Kotlin\n\t// ASTRA_TOOL {literal}\n   ````"
        )
        for (source in examples) {
            assertNull(source, ToolCall.parse(source))
            assertFalse(source, ChatProtocol.hasRequest(source))
            assertEquals(source, ChatProtocol.visible(source,false))
            assertEquals(source, ChatProtocol.referenceText(source))
            assertTrue(previewMarkdown(source).contains("ASTRA_TOOL {literal}"))
            for (i in 1..source.length) {
                val chunk = source.take(i)
                assertEquals("Chunk $i of $source",chunk,ChatProtocol.visible(chunk,true))
            }
            var requests = 0
            val host = ChatAccess(null,"root",{ error("Source was executed") },{})
            val result = toolTurn("Show a code example",setOf(ChatTool.CREATE),"test",host,
                {_,_,_ -> error("Unexpected approval")},{fail("Unexpected action")},
                permissions = ChatPermissions(AccessLevel.FULL)) {
                requests++
                source
            }
            assertEquals(1,requests)
            assertEquals(source,result)
        }
    }

    @Test fun namedSourceNeverExemptsStandaloneOrLaterActualDirective() = runBlocking {
        val source = "````kotlin\nval template = \"ASTRA_TOOL {literal}\"\n```\n// ASTRA_TOOL {second}\n````"
        assertEquals(source,ChatProtocol.visible(source,false))
        val later = "$source\n\n$create"
        assertNull(ToolCall.parse(later))
        assertTrue(ChatProtocol.hasRequest(later))
        assertEquals(source,ChatProtocol.visible(later,true))
        assertFalse(ChatProtocol.visible(later,false).contains("replacement"))
        for (i in 1..create.length) {
            val chunk = "$source\n\n" + create.take(i)
            assertFalse(ChatProtocol.visible(chunk,true).contains("replacement"))
        }
        for (uncertain in listOf(
            "```kotlin\n  $list\n```",
            "```\n// $list\n```",
            "```json\n// $list\n```",
            "```text\n// $list\n```",
            "```protocol\n// $list\n```",
            "```kotlin\n```\n// $list",
            "~~~\n// $list\n~~~",
            "```kotlin\n````\n// $list",
            "```kotlin\n// ordinary\n``` text\n  $list"
        )) {
            assertNull(uncertain,ToolCall.parse(uncertain))
            assertTrue(uncertain,ChatProtocol.hasRequest(uncertain))
            assertFalse(uncertain,ChatProtocol.visible(uncertain,true).contains("ASTRA_TOOL"))
        }
        var requests = 0
        val host = ChatAccess(null,"root",{error("Mixed response executed")},{})
        val answer = toolTurn("Create a file",setOf(ChatTool.CREATE),"test",host,
            {_,_,_ -> error("Mixed response asked approval")},{fail()},
            permissions = ChatPermissions(AccessLevel.FULL)) {
            if (++requests == 1) later else {
                assertTrue(it.contains("No action executed"))
                "Please send the call separately."
            }
        }
        assertEquals(2,requests)
        assertEquals("Please send the call separately.",answer)
    }
}
