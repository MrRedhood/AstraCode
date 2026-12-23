package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class OfflineTestToolsTest {
    @Test fun discoversConcreteTargetsAndKeepsGradleOffline(){
        val sources=mapOf(
            "app/build.gradle.kts" to "plugins { id(\"com.android.application\") }",
            "app/src/test/java/example/CalcTest.kt" to "package example\nclass CalcTest { @Test fun works() {} }",
            "src/test/java/example/LibTest.java" to "package example;\nclass LibTest { @Test public void t() {} }",
            "app/src/androidTest/java/example/UiTest.kt" to "package example\nclass UiTest { @Test fun check() {} }",
            "test_math.py" to "def test_sum(): pass",
            "test/math.test.js" to "console.log('test')",
            "tests/../../test_bad.py" to "raise Error()")
        val tests=discoverLocalTests(sources)
        assertEquals(5,tests.size)
        assertTrue(tests.single{it.name=="example.CalcTest"}.command.contains("--offline :app:testDebugUnitTest --tests"))
        assertTrue(tests.single{it.name=="example.LibTest"}.command.contains("--offline :test --tests"))
        assertTrue(tests.single{it.name=="example.UiTest"}.command.contains("connectedDebugAndroidTest"))
    }
    @Test fun coverageMapsOnlyKnownFilesAndPreservesAmbiguity(){
        val known=setOf("app/src/main/java/example/Calc.kt","lib/src/main/java/example/Calc.kt")
        val lcov="TN:\nSF:/private/p/app/src/main/java/example/Calc.kt\nDA:1,1\nDA:2,0\nend_of_record\n"
        val file=parseLcovCoverage(lcov,known).single()
        assertEquals(1,file.covered);assertEquals(listOf("app/src/main/java/example/Calc.kt"),file.matches)
        assertThrows(IllegalArgumentException::class.java){parseLcovCoverage(lcov.replace("DA:2,0","DA:1,0"),known)}
        val jacoco="""<report name="x"><package name="example"><sourcefile name="Calc.kt"><line nr="2" mi="1" ci="0"/><line nr="3" mi="0" ci="2"/></sourcefile></package></report>"""
        val ambiguous=parseJacocoCoverage(jacoco,known).single()
        assertEquals(2,ambiguous.matches.size);assertEquals(1,ambiguous.covered)
        assertThrows(IllegalArgumentException::class.java){parseJacocoCoverage("<!DOCTYPE report SYSTEM \"file:///secret\"><report/>",known)}
    }
    @Test fun mutationPatchesAreExactAndNonPassingBaselineIsIndeterminate(){
        val p="src/logic.py";val source="def enabled():\n    return True\n\ndef count():\n    return 1\n"
        val variants=localMutationCandidates(p,source)
        assertEquals(listOf(2,5),variants.map{it.line})
        val patch=localMutationPatch(p,source,variants.first())
        assertEquals(setOf(p),patch.paths)
        assertTrue(patch.text.contains("+    return False"))
        assertThrows(IllegalArgumentException::class.java){localMutationCandidates("tests/test_logic.py",source)}
        val result=LocalComparisonTestResult("a".repeat(40),0,"1","0")
        assertTrue(localMutationSummary(result).contains("Survived"))
        assertTrue(localMutationSummary(result.copy(baselineExit=1)).contains("no mutation conclusion"))
    }
}
