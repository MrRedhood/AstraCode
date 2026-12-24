package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class TestEvidenceTest {
    @Test fun actualCaseEntriesOverrideClaimsAndKeepAllOutcomes(){
        val xml="""<?xml version="1.0"?>
            <testsuites tests="99" failures="98"><testsuite name="Local suite" tests="99">
              <testcase classname="demo.CalculatorTest" name="passes" time="0.125"/>
              <testcase classname="demo.CalculatorTest" name="fails" file="app/src/test/java/demo/CalculatorTest.kt" line="12" time="0.5">
                <failure message="wrong &amp; expected">java.lang.AssertionError
                    at demo.CalculatorTest.fails(CalculatorTest.kt:12)</failure>
              </testcase>
              <testcase classname="demo.OtherTest" name="throws" time="invalid"><error message="bad">Exception</error></testcase>
              <testcase classname="demo.OtherTest" name="skipped"><skipped message="not supported"/></testcase>
              <system-out>not test results</system-out>
            </testsuite></testsuites>""".trimIndent()
        val report=parseLocalTestReport(xml.toByteArray())
        assertEquals(4,report.cases.size);assertEquals(1,report.counts[TestCaseOutcome.PASSED]);assertEquals(1,report.counts[TestCaseOutcome.FAILED])
        assertEquals(1,report.counts[TestCaseOutcome.ERROR]);assertEquals(1,report.counts[TestCaseOutcome.SKIPPED])
        assertEquals(625L,report.milliseconds);assertEquals(2,report.knownTimeCases);assertEquals(1,report.ignoredTimes)
        val failure=report.cases.single{it.outcome==TestCaseOutcome.FAILED}
        assertEquals("wrong & expected",failure.message)
        assertTrue(failure.detail.contains("CalculatorTest.kt:12"))
        assertEquals(12,failure.lineHint)
        assertEquals(contentId(xml.toByteArray()),report.digest)
        assertTrue(parseLocalTestReport("<testsuite/>".toByteArray()).cases.isEmpty())
    }
    @Test fun rejectsUnsafeMalformedNestedOrOversizeReports(){
        listOf(
            "<!DOCTYPE testsuite SYSTEM 'file:///secret'><testsuite/>",
            "<testsuite xmlns:xi='http://www.w3.org/2001/XInclude'/>",
            "<notJUnit><testcase name='x'/></notJUnit>",
            "<testsuite><system-out><testcase name='false'/></system-out></testsuite>",
            "<testsuite><testcase name='x'><testcase name='y'/></testcase></testsuite>",
            "<testsuite><testcase name='x'>"
        ).forEach{raw->assertTrue("must reject "+raw.take(50),runCatching{parseLocalTestReport(raw.toByteArray())}.isFailure)}
        val tooMany="<testsuite>"+"<testcase name='x'/>".repeat(TEST_EVIDENCE_CASES+1)+"</testsuite>"
        assertTrue(runCatching{parseLocalTestReport(tooMany.toByteArray())}.isFailure)
        assertTrue(runCatching{parseLocalTestReport(ByteArray(TEST_EVIDENCE_BYTES+1))}.isFailure)
    }
    @Test fun sourcePathsAreMatchedOnlyAgainstKnownWorkspaceAndRerunActualTargets(){
        val report=parseLocalTestReport("""<testsuite><testcase classname="demo.CalculatorTest" name="fails" file="/worker/app/src/test/java/demo/CalculatorTest.kt" line="3"><failure>at demo.CalculatorTest.fails(CalculatorTest.kt:3)</failure></testcase></testsuite>""".toByteArray())
        val case=report.cases.single()
        val path="app/src/test/java/demo/CalculatorTest.kt"
        val paths=setOf(path,"lib/src/test/java/demo/CalculatorTest.kt","../outside/CalculatorTest.kt","src/main/CalculatorTest.kt","build/CalculatorTest.kt")
        val choices=testReportSources(case,paths)
        assertEquals(path,choices.first().path)
        assertEquals(100,choices.first().rank)
        assertTrue(choices.none{it.path.startsWith("../")||it.path.startsWith("build/")})
        val source="package demo\nclass CalculatorTest {\n@Test fun fails() {}\n}"
        assertEquals(3,testEvidenceSourceLine(case,choices.first(),source))
        val context=mapOf(path to source,"app/build.gradle.kts" to "plugins { id(\"com.android.application\") }",
            "gradle/wrapper/gradle-wrapper.properties" to "distributionUrl=https://services.gradle.org/distributions/gradle-8.13-bin.zip")
        val target=reportRerunTarget(path,context)
        assertEquals("demo.CalculatorTest",target.first.name)
        assertTrue(target.second.contains("--offline --no-daemon --max-workers=2 :app:testDebugUnitTest --tests 'demo.CalculatorTest'"))
        assertThrows(IllegalStateException::class.java){reportRerunTarget(path,mapOf(path to "package demo\nclass CalculatorTest {}"))}
        assertEquals(setOf("tests/test_math.py"),testTargetContextPaths("tests/test_math.py"))
        val python=reportRerunTarget("tests/test_math.py",mapOf("tests/test_math.py" to "def test_answer(): pass"))
        assertTrue(python.second.contains("python -m pytest 'tests/test_math.py'"))
    }
    @Test fun metadataOnlyHistoryDetectsActualTransitionsAndExcludesDuplicates(){
        fun report(items:String)=parseLocalTestReport(("<testsuite name='private-suite'>"+items+"</testsuite>").toByteArray())
        val before=report("""
            <testcase classname="PrivateClass" name="first"/>
            <testcase classname="PrivateClass" name="second"><failure>private failure message</failure></testcase>
            <testcase classname="PrivateClass" name="removed"/>
            <testcase classname="PrivateClass" name="duplicate"/>
            <testcase classname="PrivateClass" name="duplicate"><failure/></testcase>
        """.trimIndent())
        val after=report("""
            <testcase classname="PrivateClass" name="first"><failure/></testcase>
            <testcase classname="PrivateClass" name="second"/>
            <testcase classname="PrivateClass" name="newcase"/>
            <testcase classname="PrivateClass" name="duplicate"/>
        """.trimIndent())
        val old=TestEvidenceSnapshot.from(before,1)
        val fresh=TestEvidenceSnapshot.from(after,2)
        assertEquals(1,old.ambiguous.size)
        val comparison=compareTestEvidence(old,fresh)
        assertEquals(1,comparison.regressions.size);assertEquals(1,comparison.recovered.size)
        assertEquals(1,comparison.new);assertEquals(1,comparison.missing)
        assertTrue(comparison.changed.isEmpty())
        val history=appendTestEvidenceHistory(listOf(old),fresh)
        assertEquals(history,appendTestEvidenceHistory(history,fresh.copy(capturedAt=3)))
        val encoded=encodeTestEvidenceHistory(history)
        val serialized=encoded.values.joinToString()
        assertFalse(serialized.contains("PrivateClass"));assertFalse(serialized.contains("private-suite"));assertFalse(serialized.contains("private failure message"))
        assertEquals(history,decodeTestEvidenceHistory(encoded))
    }
    @Test fun actualProjectReportLoadsWithinBoundAndRejectsOversize(){
        val root=java.nio.file.Files.createTempDirectory("bounded-test-report")
        try{
            com.astracode.filesystem.FileManagementSystem(root).use{storage->
                val xml="<testsuite><testcase name='fixture'/></testsuite>"
                storage.writeBytes("test-results/report.xml",xml.toByteArray())
                assertEquals(1,loadLocalTestReport(storage,"test-results/report.xml").cases.size)
                storage.writeBytes("test-results/report.xml",ByteArray(TEST_EVIDENCE_BYTES+1))
                assertTrue(runCatching{loadLocalTestReport(storage,"test-results/report.xml")}.isFailure)
            }
        }finally{root.toFile().deleteRecursively()}
    }
}
