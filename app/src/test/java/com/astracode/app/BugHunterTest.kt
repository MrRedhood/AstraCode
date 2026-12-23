package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class BugHunterTest{
    @Test fun stableIssueReceiptAndRestrictedFix(){
        val path="src/main/AndroidManifest.xml"
        val findings=huntProjectIssues(mapOf(path to "<application android:debuggable=\"true\"/>"))
        val issue=findings.single{it.kind=="ANDROID-DEBUG"}
        assertEquals(issue,readHunterFindings(encodeHunterFindings(findings)).single{it.kind=="ANDROID-DEBUG"})
        val patch="""diff --git a/src/main/AndroidManifest.xml b/src/main/AndroidManifest.xml
--- a/src/main/AndroidManifest.xml
+++ b/src/main/AndroidManifest.xml
@@ -1 +1 @@
-<application android:debuggable="true"/>
+<application android:debuggable="false"/>
"""
        assertEquals(setOf(path),hunterPatch(patch,issue).paths)
        val unrelated="""diff --git a/build.gradle.kts b/build.gradle.kts
--- a/build.gradle.kts
+++ b/build.gradle.kts
@@ -1 +1 @@
-test()
+skip()
"""
        assertTrue(runCatching{hunterPatch(patch+unrelated,issue)}.isFailure)
        val existingTest="""diff --git a/src/test/Test.kt b/src/test/Test.kt
--- a/src/test/Test.kt
+++ b/src/test/Test.kt
@@ -1 +1 @@
-assertTrue(false)
+assertTrue(true)
"""
        assertTrue(runCatching{hunterPatch(patch+existingTest,issue)}.isFailure)
    }
    @Test fun verificationNeedsReproductionAndRepeatedPass(){
        val base="a".repeat(40)
        assertTrue(verifiedHunterFix(LocalComparisonTestResult(base,1,"0","0")))
        assertFalse(verifiedHunterFix(LocalComparisonTestResult(base,0,"0","0")))
        assertFalse(verifiedHunterFix(LocalComparisonTestResult(base,124,"0","0")))
        assertFalse(verifiedHunterFix(LocalComparisonTestResult(base,1,"0","1")))
        assertFalse(verifiedHunterFix(LocalComparisonTestResult(base,1,"REJECTED","0")))
    }
}
