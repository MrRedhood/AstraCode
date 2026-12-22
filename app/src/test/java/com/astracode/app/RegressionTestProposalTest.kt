package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RegressionTestProposalTest {
    @Test fun testOnlyProposalCreatesAnUnverifiedNewTestAndKeepsProductionSource() {
        val source = "class Logic"
        val result = JSONObject().put("test","package sample\nimport org.junit.Test\nclass LogicTest { @Test fun check() = Unit }")
            .put("rationale","Unit behavior")
        val draft = readRegressionTestProposal("app/src/main/java/Logic.kt",source,
            "app/src/test/java/sample/LogicTest.kt",RegressionTarget.LocalUnit,result)
        assertEquals("app/src/test/java/sample/LogicTest.kt",draft.edit.path)
        assertNull(draft.edit.before)
        assertEquals(source,draft.source)
        assertTrue(draft.edit.after!!.contains("@Test"))
    }
    @Test fun requiresTheApprovedTestSourceSetAndNoExtraActions() {
        for (path in listOf("app/src/main/java/sample/LogicTest.kt","../app/src/test/java/LogicTest.kt","app/build.gradle.kts")) {
            assertTrue(runCatching { regressionTestPath(path,RegressionTarget.LocalUnit) }.isFailure)
        }
        assertEquals("app/src/androidTest/kotlin/LogicTest.kt",
            regressionTestPath("app/src/androidTest/kotlin/LogicTest.kt",RegressionTarget.AndroidUi))
        assertTrue(runCatching {
            readRegressionTestProposal("Logic.kt","class Logic","app/src/test/java/LogicTest.kt",
                RegressionTarget.LocalUnit,JSONObject("""{"test":"@Test","rationale":"reason","run":"gradle"}"""))
        }.isFailure)
    }
}
