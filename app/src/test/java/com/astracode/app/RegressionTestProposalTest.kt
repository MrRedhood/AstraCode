package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RegressionTestProposalTest {
    @Test fun verificationRequiresFreshExactGeneratedClassPassingReport() {
        val draft = readRegressionTestProposal("app/src/main/java/Logic.kt","class Logic",
            "app/src/test/java/sample/LogicTest.kt",RegressionTarget.LocalUnit,
            JSONObject().put("test","package sample\nclass LogicTest { @Test fun check() = Unit }").put("rationale","Test logic"))
        val path = requireNotNull(proposedLocalReportPath(draft))
        assertEquals("app/build/test-results/testDebugUnitTest/TEST-sample.LogicTest.xml",path)
        assertNull(proposedLocalReportPath(draft.copy(target=RegressionTarget.AndroidUi)))
        val root = java.nio.file.Files.createTempDirectory("regression-evidence").toFile().canonicalFile
        try {
            val file = java.io.File(root,path).apply { parentFile.mkdirs() }
            val since = System.currentTimeMillis() - 1000
            file.writeText("""<testsuite name="sample.LogicTest" tests="3" skipped="1" failures="0" errors="0"><testcase classname="sample.LogicTest" name="a"/><testcase classname="sample.LogicTest" name="b"/><testcase classname="sample.LogicTest" name="c"><skipped/></testcase></testsuite>""")
            assertEquals(2,verifyGeneratedRegressionReport(root,path,since,null))
            val stamp = requireNotNull(regressionReportStamp(root,path))
            assertTrue(runCatching { verifyGeneratedRegressionReport(root,path,since,stamp) }.isFailure)
            assertTrue(runCatching { verifyGeneratedRegressionReport(root,path,System.currentTimeMillis()+1000,null) }.isFailure)
            file.writeText("""<testsuite name="sample.OtherTest" tests="3" skipped="0" failures="0" errors="0"/>""")
            assertTrue(runCatching { verifyGeneratedRegressionReport(root,path,since,null) }.isFailure)
            file.writeText("""<testsuite name="sample.LogicTest" tests="3" skipped="0" failures="1" errors="0"/>""")
            assertTrue(runCatching { verifyGeneratedRegressionReport(root,path,since,null) }.isFailure)
            file.writeText("""<!DOCTYPE testsuite SYSTEM "file:///etc/passwd"><testsuite name="sample.LogicTest" tests="3" skipped="1" failures="0" errors="0"><testcase classname="sample.LogicTest" name="a"/><testcase classname="sample.LogicTest" name="b"/><testcase classname="sample.LogicTest" name="c"><skipped/></testcase></testsuite>""")
            assertTrue(runCatching { verifyGeneratedRegressionReport(root,path,since,null) }.isFailure)
            file.writeText("""<testsuite name="sample.LogicTest" tests="3" skipped="1" failures="0" errors="0"><testcase classname="sample.LogicTest" name="a"><failure/></testcase><testcase classname="sample.LogicTest" name="b"/><testcase classname="sample.LogicTest" name="c"><skipped/></testcase></testsuite>""")
            assertTrue(runCatching { verifyGeneratedRegressionReport(root,path,since,null) }.isFailure)
            assertNull(regressionReportStamp(root,"../outside.xml"))
        } finally { root.deleteRecursively() }
    }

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
