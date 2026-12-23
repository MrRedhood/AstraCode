package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class GradleDependencyInsightTest {
    private val hash="a".repeat(64)
    private val fixture="""
$INSIGHT_BEGIN
> Task :app:dependencyInsight
com.demo:library:2.0
  Selection reasons:
      - By conflict resolution: between versions 2.0 and 1.0

com.demo:library:1.0 -> 2.0
\--- releaseRuntimeClasspath
com.demo:library:2.0
\--- releaseRuntimeClasspath
BUILD SUCCESSFUL in 1s
$INSIGHT_END
""".trimIndent()

    @Test fun actualReportFieldsExposeSelectedAndRequestedVersionsWithoutGuessing() {
        val parsed=parseDependencyInsight(fixture,"app","releaseRuntimeClasspath","com.demo:library",hash)
        assertEquals(setOf("2.0"),parsed.selected)
        assertEquals(setOf("1.0","2.0"),parsed.requested)
        assertTrue(parsed.conflict);assertFalse(parsed.unresolved)
        assertTrue(parsed.selectionReasons.single().contains("conflict resolution"))
        assertTrue(parseDependencyInsight(fixture.replace("1.0 -> 2.0","1.0 FAILED"),"app","releaseRuntimeClasspath","com.demo:library",hash).unresolved)
        assertTrue(parseDependencyInsight(fixture.replace("1.0 -> 2.0","1.0 -> other:replacement:3.0"),"app","releaseRuntimeClasspath","com.demo:library",hash).unresolved)
        assertTrue(runCatching { parseDependencyInsight(fixture.replace(INSIGHT_END,""),"app","releaseRuntimeClasspath","com.demo:library",hash) }.isFailure)
        assertTrue(runCatching { dependencyInsightCommand("app","releaseRuntimeClasspath","x:y;bad",true) }.isFailure)
    }
    @Test fun strictConstraintEditsOnlyOneBalancedModuleDependencyBlockAndRejectsExistingPolicy() {
        val source="""
buildscript { dependencies { classpath("com.demo:plugin:1") } }
dependencies {
    implementation("com.demo:parent:1")
    // com.demo:library from upstream
}
""".trimIndent()
        val patch=previewGradleResolutionConstraint("app/build.gradle.kts",source,"implementation","com.demo:library","2.0")
        val after=requireNotNull(patch.after)
        assertTrue(after.contains("add(\"implementation\", \"com.demo:library:2.0\")"))
        assertTrue(after.contains("version { strictly(\"2.0\") }"))
        assertTrue(after.contains("buildscript { dependencies { classpath(\"com.demo:plugin:1\") } }"))
        assertTrue(after.contains("implementation(\"com.demo:parent:1\")"))
        assertTrue(runCatching { previewGradleResolutionConstraint("app/build.gradle.kts",after,"implementation","com.demo:library","1.0") }.isFailure)
        assertTrue(runCatching { previewGradleResolutionConstraint("app/build.gradle.kts",source+"\ndependencies {}","implementation","com.demo:library","2.0") }.isFailure)
        assertTrue(runCatching { previewGradleResolutionConstraint("app/build.gradle",source,"classpath","com.demo:library","2.0") }.isFailure)
        assertTrue(runCatching { previewGradleResolutionConstraint("app/build.gradle",source,"implementation","com.demo:library","1.+") }.isFailure)
    }
}
