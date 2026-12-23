package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ResolvedSbomTest {
    private val fixture="""
$SBOM_BEGIN

> Task :app:dependencies
------------------------------------------------------------
Project ':app'
------------------------------------------------------------
releaseRuntimeClasspath - Runtime classpath
+--- com.acme:base:1.0 -> 2.0
|    +--- com.acme:child:3
|    \--- com.acme:more:4
+--- com.acme:child:3 (*)
+--- com.acme:platform:2 (c)
\--- project :lib
     \--- com.acme:child:3 (*)

(c) - A dependency constraint
(*) - Repeated dependencies

BUILD SUCCESSFUL in 1s
$SBOM_END
""".trimIndent()
    @Test fun observedSelectedVersionsInternalModulesAndTransitiveEdges() {
        val bom=parseResolvedGradleInventory(fixture,"app","releaseRuntimeClasspath")
        assertEquals(4,bom.components.size)
        assertEquals(1,bom.constraints)
        assertEquals(setOf("maven:com.acme:base:2.0","maven:com.acme:child:3","gradle-project::lib"),bom.edges[bom.rootRef])
        assertEquals(setOf("maven:com.acme:child:3","maven:com.acme:more:4"),bom.edges["maven:com.acme:base:2.0"])
        assertEquals(setOf("maven:com.acme:child:3"),bom.edges["gradle-project::lib"])
        val json=JSONObject(bom.cycloneDx("app","releaseRuntimeClasspath","a".repeat(64)))
        assertEquals(4,json.getJSONArray("components").length())
        assertEquals(5,json.getJSONArray("dependencies").length())
        assertEquals("incomplete",json.getJSONArray("compositions").getJSONObject(0).getString("aggregate"))
        assertTrue(json.toString().contains("pkg:maven/com.acme/base@2.0"))
    }
    @Test fun refusesTruncatedUnresolvedOrAmbiguousDependencyReports() {
        fun rejected(text:String)=assertTrue(runCatching { parseResolvedGradleInventory(text,"app","releaseRuntimeClasspath") }.isFailure)
        rejected(fixture.replace(SBOM_BEGIN,""))
        rejected(fixture.replace(SBOM_END,""))
        rejected(fixture.replace("com.acme:base:1.0 -> 2.0","com.acme:base:1.0 FAILED"))
        rejected(fixture.replace("com.acme:base:1.0 -> 2.0","com.acme:base:1.0 (n)"))
        rejected(fixture.replace("com.acme:base:1.0 -> 2.0","unrecognized dependency"))
        rejected(fixture.replace("BUILD SUCCESSFUL","BUILD FAILED"))
        rejected(fixture.replace("releaseRuntimeClasspath - Runtime classpath","other - Runtime classpath"))
        rejected(fixture.replace("com.acme:base:1.0 -> 2.0","com.acme:base:2.0 (*)"))
        assertTrue(runCatching { resolvedSbomCommand("app; rm","runtimeClasspath",true) }.isFailure)
        val command=resolvedSbomCommand("app","runtimeClasspath",true)
        assertTrue(command.contains("sh gradlew --offline"))
        assertTrue(command.contains(":app:dependencies --configuration runtimeClasspath"))
    }
}
