package com.astracode.app

import com.astracode.connectors.DeveloperExtension
import com.astracode.connectors.DeveloperExtensions
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StudioUpgradeTest {
    @Test fun planEnforcesReadOnlyEvenUnderFullAccess() = runBlocking {
        val all = ChatTool.entries.toSet()
        val tools = toolsForTurn(all,true)
        assertTrue(tools.containsAll(setOf(ChatTool.LIST,ChatTool.READ,ChatTool.SKILL)))
        assertTrue(tools.all { it.grant == Grant.READ })
        assertEquals(all,toolsForTurn(all,false))
        assertEquals(emptySet<ChatTool>(),toolsForTurn(setOf(ChatTool.DELETE),true))
        for (action in listOf("""{"name":"CREATE","input":"file.kt","replacement":"data"}""",
            """{"name":"TERMINAL","input":"pwd"}""","""{"name":"DELETE","input":"file.kt"}""")) {
            val reply = toolTurn(planRequest("plan"),tools,"test",
                ChatAccess(null,"root",{ error("Executed a write") },{}),
                {_,_,_ -> error("Requested a write")},{fail()},permissions = ChatPermissions(AccessLevel.FULL)) {
                "ASTRA_TOOL $action"
            }
            assertTrue(reply.contains("No action taken"))
        }
    }
    @Test fun comparisonCannotChangeWorkspaceOrLaunchSubagentsEvenWithFullAccess() = runBlocking {
        val tools = toolsForTurn(ChatTool.entries.toSet(),planning = false,comparison = true)
        assertTrue(ChatTool.READ in tools)
        assertTrue(tools.all { it.grant == Grant.READ })
        for (operation in listOf("WRITE","DELETE","TERMINAL","AGENT","DELEGATE","INSTALL","SANDBOX")) {
            val replacement = if (operation in setOf("WRITE","AGENT","DELEGATE")) ",\"replacement\":\"data\"" else ""
            val request = "ASTRA_TOOL {\"name\":\"$operation\",\"input\":\"example\"$replacement}"
            assertEquals(operation,ToolCall.parse(request)?.tool?.name)
            val denied = toolTurn("compare",tools,"agent",
                ChatAccess(null,"project",{ error("A competing agent executed a tool outside read-only") },{}),
                { _,_,_ -> error("Restricted tool should never request change approval") },{ fail() },
                permissions = ChatPermissions(AccessLevel.FULL),
                readOnlyReason = "Comparison agents are limited to read-only tools.") { request }
            assertEquals(operation,"No action taken. Comparison agents are limited to read-only tools.",denied)
        }
    }
    @Test fun selectedSkillsRemainDiscoverable() {
        val all = DeveloperExtensions.bundled.filter { it.skill != null }
        assertTrue(all.size > 3)
        val context = skillContext("test",all)
        all.forEach { assertTrue(it.name,context.contains(it.name) || context.contains(it.id)) }
        val big = (1..120).map { DeveloperExtension("Skill $it","1","skill-$it",skill = "z".repeat(8000)) } +
            DeveloperExtension("Geometry","1","geometry",skill="high-priority term")
        val bounded = skillContext("Geometry",big)
        assertTrue(bounded.length < 30000 && bounded.contains("high-priority term"))
        big.forEach { assertTrue(bounded.contains(it.name)) }
    }
    @Test fun dependenciesAndBudgets() {
        fun job(id: String,vararg requires: Int) = Assignment(id,listOf("$id.kt"),requires.toSet())
        val tasks = listOf(job("ui",2),job("data"),job("tests",1,2),job("independent"))
        assertEquals(listOf(listOf("data","independent"),listOf("ui"),listOf("tests")),
            assignmentWaves(tasks,2).map { it.map(Assignment::task) })
        assertTrue(runCatching { assignmentWaves(listOf(job("a",2),job("b",1)),1) }.isFailure)
        assertTrue(runCatching { assignmentWaves(listOf(job("a",3)),1) }.isFailure)
        val budget = TaskBudget()
        budget.command(1)
        assertTrue(runCatching { budget.command(1) }.isFailure)
        budget.account("abcd",1)
        assertTrue(runCatching { budget.account("e",1) }.isFailure)
    }
    @Test fun versionChangesAreLiteralAndMonotonic() {
        val text = """    versionName = "1.0"
    versionCode = 9
    targetSdk = 35"""
        val next = nextRelease(text,"10","1.1")
        assertTrue("versionCode = 10" in next && "1.1" in next)
        assertTrue("Raise target SDK" in readiness(next,"",36))
        assertTrue(runCatching { nextRelease(text,"9","1.0") }.isFailure)
        assertTrue(runCatching { nextRelease(text + "\n" + text,"10","1") }.isFailure)
        assertTrue(runCatching { nextRelease(text,"10","a\nb") }.isFailure)
    }
    @Test fun generatedResourcesAreXmlAndPermissionChangesReversible() {
        val xml = """<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:icon="@mipmap/old"/></manifest>"""
        val permission = "android.permission.CAMERA"
        val next = manifestUpdate(xml,mapOf(permission to true),true)
        assertEquals(setOf(permission), permissionsIn(next))
        assertTrue(permissionsIn(manifestUpdate(next,mapOf(permission to false),false)).isEmpty())
        assertTrue("@mipmap/astra_launcher" in next)
        for (style in iconShapes.keys) {
            val files = iconResources(style,"#111111")
            for (source in files.values + next) DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(ByteArrayInputStream(source.toByteArray()))
        }
        assertTrue(runCatching { iconResources("Star","#00\"") }.isFailure)
    }
    @Test fun adbAndSqlInputValidation() {
        assertEquals("adb connect 192.168.0.1:4444",adbAction("192.168.0.1:4444","Connect",""))
        assertTrue(runCatching { adbAction("10.0.0.1:23;x","Connect","") }.isFailure)
        assertTrue(runCatching { adbAction("10.0.0.1:23","Pair","abc123") }.isFailure)
        assertEquals("UPDATE",sqlOperation("update t set name='a';"))
        for (invalid in listOf("attach 'x' as b","select 1;delete from t","drop table t"))
            assertTrue(runCatching { sqlOperation(invalid) }.isFailure)
    }
    @Test fun bundleParserAcceptsOnlyBoundedXmlNodes() {
        fun field(id: Int,value: String) = (id*8+2).toChar().toString() + value.length.toChar() + value
        val permission = field(3,"uses-permission") + field(4,field(2,"name")+field(3,"android.permission.INTERNET"))
        val xml = field(1,field(3,"manifest")+field(5,field(1,permission)))
        assertEquals(setOf("android.permission.INTERNET"),bundleManifest(xml.toByteArray()).second)
        assertTrue(runCatching { bundleManifest(xml.toByteArray().dropLast(1).toByteArray()) }.isFailure)
    }
}
