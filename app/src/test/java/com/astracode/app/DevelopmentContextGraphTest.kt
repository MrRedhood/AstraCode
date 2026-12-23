package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class DevelopmentContextGraphTest {
    private fun nodeId(c:String)=c.repeat(32)
    private val source="src/Main.kt"
    private val test="src/test/MainTest.kt"
    private val files=mapOf(source to "class InvoiceService {}",test to "class InvoiceTest { val service = InvoiceService() }","src/Screen.kt" to "class Screen { val service = InvoiceService() }")
    private val req=ContextGraphNode(nodeId("a"),ContextNodeKind.REQUIREMENT,"Invoice total calculation")
    private val src=ContextGraphNode(nodeId("b"),ContextNodeKind.SOURCE,"Invoice implementation",source,contentId(files.getValue(source).toByteArray()))
    private val tst=ContextGraphNode(nodeId("c"),ContextNodeKind.TEST,"Invoice regression",test,contentId(files.getValue(test).toByteArray()))
    private val graph=DevelopmentContextGraph(listOf(req,src,tst),listOf(ContextGraphLink(req.id,src.id,"implements"),ContextGraphLink(src.id,tst.id,"verifies")))
    @Test fun typedGraphRoundTripAndCurrentReferences(){
        assertEquals(graph,DevelopmentContextGraph.decode(graph.encode()))
        assertTrue(src.current(files))
        assertFalse(src.current(files+(source to "changed")))
        val context=graph.context("Invoice",files)
        assertTrue(context.contains("REQUIREMENT"));assertTrue(context.contains("current hash"));assertTrue(context.contains("verifies"))
        assertTrue(graph.context("Invoice",files+(source to "changed")).contains("STALE"))
        assertEquals("",graph.context("unrelated",files))
    }
    @Test fun rejectsDanglingLinksAndReservedPaths(){
        assertTrue(runCatching{graph.copy(links=listOf(ContextGraphLink(req.id,nodeId("d"),"affects"))).validate()}.isFailure)
        assertTrue(runCatching{src.copy(path="../outside").validate()}.isFailure)
    }
    @Test fun preChangeEstimateReportsRemovedSymbolAndActualCandidateTests(){
        val impact=estimateChangeImpact(files,source,"class NewService {}",graph)
        assertTrue("InvoiceService" in impact.changedDeclarations)
        assertTrue(test in impact.tests)
        assertTrue(test in impact.graphTests)
        assertTrue("src/Screen.kt" in impact.direct)
        assertTrue(contextTestPath("src/androidTest/Foo.kt"))
        assertFalse(contextTestPath("src/Controller.kt"))
    }
}
