package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class NegotiationDecisionTest{
    private val source="src/Main.kt"
    private fun patch(value:String)=negotiationPatch("""diff --git a/src/Main.kt b/src/Main.kt
--- a/src/Main.kt
+++ b/src/Main.kt
@@ -1 +1 @@
-before
+$value
""",source)
    @Test fun mediatorCannotSelectFailingOrUnverifiedMerge(){
        val a=patch("left");val b=patch("right");val merged=patch("combined")
        val base="a".repeat(40)
        val evidence=LocalComparisonTestResult(base,1,"0","1")
        assertEquals(a,negotiateSelectedPatch(NegotiatedPosition(NegotiationChoice.LEFT,"A passed",null),a,b,evidence,null))
        assertNull(negotiateSelectedPatch(NegotiatedPosition(NegotiationChoice.RIGHT,"B proposed",null),a,b,evidence,null))
        val decision=NegotiatedPosition(NegotiationChoice.MERGE,"Reconcile",merged)
        assertNull(negotiateSelectedPatch(decision,a,b,evidence,null))
        assertEquals(merged,negotiateSelectedPatch(decision,a,b,evidence,LocalComparisonTestResult(base,1,"0","0")))
        assertNull(negotiateSelectedPatch(decision,a,b,evidence,LocalComparisonTestResult("b".repeat(40),1,"0","0")))
        assertNull(negotiateSelectedPatch(NegotiatedPosition(NegotiationChoice.LEFT,"A",null),a,b,evidence.copy(baselineExit=124),null))
    }
    @Test fun strictNegotiationScopeAndStructuredPosition(){
        assertEquals(NegotiationChoice.LEFT,parseNegotiationPosition("""{"choice":"LEFT","reason":"Actual test evidence","patch":""}""",source).choice)
        assertTrue(runCatching{negotiationPatch(patch("new").text,"Other.kt")}.isFailure)
        assertTrue(runCatching{parseNegotiationPosition("""{"choice":"MERGE","reason":"merge","patch":""}""",source)}.isFailure)
        assertTrue(runCatching{parseNegotiationPosition("""{"choice":"LEFT","reason":"ok","patch":"","tool":"write"}""",source)}.isFailure)
    }
}
