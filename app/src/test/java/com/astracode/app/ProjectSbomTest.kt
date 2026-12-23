package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProjectSbomTest {
    @Test fun declaresBoundedFixedDependenciesAndNeverClaimsCompleteness() {
        val files = mapOf("app/build.gradle.kts" to """
            dependencies {
                implementation("org.example:lib:1.2.3")
                implementation("org.example:lib:1.2.3")
                implementation("org.example:lib:2.0")
                implementation("org.example:dynamic:1.+")
                implementation("org.example:unstable:1-SNAPSHOT")
                // implementation("org.example:comment:1")
                implementation(libs.alias)
            }
        """.trimIndent(),
            "core/build.gradle" to "dependencies { implementation 'org.example:lib:2.0' }",
            "app/src/main/Q.kt" to """implementation("ignored:source:9")""")
        val result = declaredGradleSbom(files)
        assertEquals(2,result.count)
        assertEquals(2,result.inspectedScripts)
        val doc = JSONObject(result.json)
        assertEquals("CycloneDX",doc.getString("bomFormat"))
        assertEquals("1.7",doc.getString("specVersion"))
        assertEquals("incomplete",doc.getJSONArray("compositions").getJSONObject(0).getString("aggregate"))
        val components = doc.getJSONArray("components")
        assertEquals("pkg:maven/org.example/lib@1.2.3",components.getJSONObject(0).getString("purl"))
        assertEquals("pkg:maven/org.example/lib@2.0",components.getJSONObject(1).getString("purl"))
        assertFalse(result.json.contains("org.example:comment"))
        assertFalse(result.json.contains("app/src/main"))
        assertTrue(result.json.contains("resolved/transitive"))
        assertEquals(result.json,declaredGradleSbom(files.toList().reversed().toMap()).json)
    }
}
