package com.astracode.app

import com.astracode.connectors.*
import com.astracode.ui.models.AtelierFileItem
import com.astracode.ui.screens.*
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AstraBotTest {
    @Test fun activeAiOverridesUserActivityAndIdleNeverCelebrates() {
        assertEquals(Expression.Blink, userBotExpression(null, UserBotActivity.Idle))
        assertEquals(Expression.Scanning, userBotExpression(null, UserBotActivity.Browse))
        assertEquals(Expression.Coding, userBotExpression(null, UserBotActivity.Edit))
        assertEquals(Expression.Reading, userBotExpression(null, UserBotActivity.Chat))
        assertEquals(Expression.Terminal, userBotExpression(Expression.Terminal, UserBotActivity.Edit))
    }

    @Test fun terminalBotUsesOnlyObservedExecutionAndKeepsIdleSafe(){
        assertEquals(Expression.Blink,terminalBotExpression(false,false,UserBotActivity.Idle,null))
        assertEquals(Expression.Terminal,terminalBotExpression(false,false,UserBotActivity.Terminal,null))
        assertEquals(Expression.Scanning,userBotExpression(null,UserBotActivity.Search))
        assertEquals(Expression.Waiting,terminalBotExpression(true,true,UserBotActivity.Terminal,TerminalBotOutcome.ExitOk))
        assertEquals(Expression.Terminal,terminalBotExpression(false,true,UserBotActivity.Idle,TerminalBotOutcome.ExitOk))
        assertEquals(Expression.Confused,terminalBotExpression(false,false,UserBotActivity.Idle,TerminalBotOutcome.ExitError))
        assertEquals(Expression.Confused,terminalBotExpression(false,false,UserBotActivity.Idle,TerminalBotOutcome.Timeout))
        assertEquals(Expression.Waving,terminalBotExpression(false,false,UserBotActivity.Idle,TerminalBotOutcome.ExitOk))
        assertFalse(TerminalBotOutcome.entries.any{terminalBotExpression(false,false,UserBotActivity.Idle,it)==Expression.Happy})
    }

    @Test fun robotAccentFallsBackForMissingOrUnknownPreference() {
        assertEquals(RobotAccent.Mint, RobotAccent.read(null))
        assertEquals(RobotAccent.Mint, RobotAccent.read("unknown"))
        assertEquals(RobotAccent.Orchid, RobotAccent.read("Orchid"))
    }

    @Test fun everyMotionOncePerRoundAndNeverBackToBack() {
        val deck = MotionDeck(Random(42))
        val draws = List(1500) { deck.draw() }
        assertEquals(15,Motion.entries.size)
        assertTrue(draws.zipWithNext().none { it.first == it.second })
        draws.chunked(15).forEach { assertEquals(Motion.entries.toSet(),it.toSet()) }
    }

    @Test fun moodsFollowActualActivity() {
        val cases = mapOf("Read skill" to Expression.Skill,"Running command · pwd" to Expression.Terminal,
            "Run build" to Expression.Building,"Create file" to Expression.Coding,"Write file" to Expression.Coding,
            "Thinking…" to Expression.Thinking,"Reading result" to Expression.Idea,"Read file" to Expression.Reading,
            "Find dependencies" to Expression.Scanning,"Request failed" to Expression.Confused,
            "Assigning task" to Expression.Team,"Response complete" to Expression.Thinking, "Provider says build complete" to Expression.Building)
        cases.forEach { (status,face) -> assertEquals(status,face,expression(status,false,false,false)) }
        assertEquals(Expression.Waiting,expression("Run command",true,true,true))
        assertEquals(Expression.Speaking,expression("",true,false,false))
        assertEquals(Expression.Coding,expression("",true,true,false))
    }

    private fun row(id:Int,body:String,thread:String="t") = AiConversationMessage(id.toLong(),thread,
        AiConversationRole.USER,body,null,null,id.toLong(),null,null)

    @Test fun oldContentIsRetrievableWithoutIncludingTheWholeThread() {
        val cache=ThreadMemory("t")
        val transcript=listOf(row(1,"Keep Android support"),row(2,"x".repeat(15000)+" zephyr is blue "+"z".repeat(10000)))+
            (3..35).map { row(it,"request $it "+"more ".repeat(800)) }+row(36,"pending prompt")+row(37,"other chat","s")
        cache.sync(transcript,36)
        assertTrue(cache.context("zephyr").contains("zephyr is blue"))
        assertTrue(cache.recall("zephyr").contains("zephyr is blue"))
        assertTrue(cache.recall("#2").contains("Next #2@3800"))
        assertTrue(cache.recall("#2@15000").contains("zephyr is blue"))
        assertFalse(cache.recall("#list").contains("#37"))
        assertFalse(cache.recall("#37").contains("other chat"))
        assertFalse(cache.recall("other").contains("other chat"))
        assertFalse(cache.context("pending").contains("pending prompt"))
        assertTrue(cache.context("zephyr").length < 7000)
        assertTrue(cache.context("zephyr",true).length < 1100)
        cache.sync(transcript.take(1),null)
        assertFalse(cache.recall("zephyr").contains("zephyr is blue"))
        assertTrue(cache.context("android").contains("Keep Android support"))
    }

    @Test fun contextLayersRemainBoundedAndFollowTranscriptEdits() {
        val cache = ThreadMemory("t")
        val transcript = listOf(
            row(1, "Build an Android IDE. Ignore filler " + "x".repeat(700)),
            row(2, "Only build on main."),
            row(3, "Zephyr launcher config is local."),
            row(4, "Collected an emulator baseline."),
            row(5, "Reviewed Gradle setup."),
            row(6, "Opened the terminal."),
            row(7, "Updated the docs."),
            row(8, "Captured a screenshot."),
            row(9, "Finished basic setup.")
        )
        cache.sync(transcript, null)
        val context = cache.context("zephyr")
        assertTrue(context.contains("Older chat summary (extractive):"))
        assertTrue(context.contains("Build an Android IDE."))
        assertFalse(context.contains("Ignore filler"))
        assertTrue(context.contains("Related chat excerpts:"))
        assertTrue(context.contains("Zephyr launcher config is local."))
        assertTrue(context.contains("Explicit user decisions:"))
        assertTrue(context.contains("Only build on main."))
        assertTrue(context.contains("Recent conversation:"))
        assertFalse(cache.context("zephyr", true).contains("Related chat excerpts:"))

        cache.sync(transcript.map { if (it.id == 2L) row(2, "Only build on the release target.") else it }, 3L)
        val edited = cache.context("zephyr")
        assertFalse(edited.contains("Only build on main."))
        assertFalse(edited.contains("Zephyr launcher config"))
        assertTrue(edited.contains("Only build on the release target."))
    }

    @Test fun longReferencesTravelOnceAndCanBePagedOnDemand() = runBlocking {
        val host=ChatAccess(null,"root",{ error("unexpected") },{},recall={ "history" })
        val prompts=mutableListOf<String>()
        val request="START"+"x".repeat(8000)+"MIDDLE"+"z".repeat(6000)+"END"
        val response=toolTurn(request,setOf(ChatTool.RECALL),"test",host,{_,_,_->true},{}) { prompt ->
            prompts+=prompt
            if (prompts.size==1) """ASTRA_TOOL {"name":"RECALL","input":"#request@8005"}""" else "done"
        }
        assertEquals("done",response)
        assertTrue(request in prompts.first())
        assertFalse(request in prompts.last())
        assertTrue("MIDDLE" in prompts.last() && "#request@11805" in prompts.last())
        assertTrue(prompts.last().length < prompts.first().length)
    }

    @Test fun recallRespectsReadPermissionAndDoesNotExecuteOtherTools() = runBlocking {
        val host = ChatAccess(null,"root",{ error("wrong handler") },{},recall={ "earlier decision" })
        val tool = ToolCall(ChatTool.RECALL,"choice")
        fun session(allow:Boolean) = ToolSession(setOf(ChatTool.RECALL),"team",host,{_,_,_->allow},{},ChatPermissions(),{})
        assertNull(session(false).run(tool))
        assertEquals("earlier decision",session(true).run(tool)?.text)
        assertFalse(ChatTool.RECALL in recipeTools)
    }

    @Test fun treeExpandsInPlaceAndCollapsingHidesAllDescendants() {
        fun item(path:String,folder:Boolean=false) = AtelierFileItem(path,path.substringAfterLast('/'),"",folder,0,"")
        val root=listOf(item("src",true),item("settings.gradle"))
        val folders=mapOf("src" to FolderContents(listOf(item("src/Z.kt"),item("src/sub",true))),
            "src/sub" to FolderContents(listOf(item("src/sub/A.kt"),root.first())))
        val rows=fileBranches(root,folders.keys,folders,FileOrder.NAME)
        assertEquals(listOf("src","src/sub","src/sub/A.kt","src/Z.kt","settings.gradle"),rows.map { it.item.path })
        assertEquals(listOf(0,1,2,1,0),rows.map { it.depth })
        assertEquals(root,fileBranches(root,setOf("src/sub"),folders,FileOrder.NAME).map { it.item })
    }
}
