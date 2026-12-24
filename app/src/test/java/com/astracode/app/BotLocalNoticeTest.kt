package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class BotLocalNoticeTest {
    @Test fun busyIsNeverReportedAsSuccess(){
        val result=BotBuildNotice(BotBuildState.Success,0,10)
        val rows=botNoticeRows(result,true,null,true,true,emptyList())
        assertTrue(rows.any{it.title=="Build running"})
        assertTrue(rows.none{it.title=="Build succeeded"})
        assertTrue(rows.any{it.target==BotNoticeTarget.Approval})
        assertTrue(rows.any{it.title=="Terminal running"})
    }
    @Test fun failureAndActualTerminalResultStayDistinct() {
        val result=BotBuildNotice(BotBuildState.Failed,2,10)
        val rows=botNoticeRows(result,false,TerminalBotReceipt(TerminalBotOutcome.ExitOk,20),false,false,emptyList())
        assertEquals(listOf("Build failed","Command exited 0"),rows.map{it.title})
        assertTrue(rows.none{it.title=="Build succeeded"})
    }
    @Test fun contextualTipsAreLocalAndDifferent(){
        assertEquals(UserBotActivity.entries.size,UserBotActivity.entries.map(::botContextTip).distinct().size)
        assertEquals(5,BotTutorialStep.entries.size)
    }
}
