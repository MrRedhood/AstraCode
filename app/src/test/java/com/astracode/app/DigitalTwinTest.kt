package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class DigitalTwinTest{
    @Test fun unifiesActualSavedSchemaNavigationDependenciesAndHistoricalEvidenceIncrementally(){
        val files=mapOf(
            "app/src/Main.kt" to """@Composable
fun HomeScreen() { composable("home") { Text("Home") } }
""",
            "api.json" to """{"openapi":"3.0.0","paths":{"/users":{"get":{"summary":"List users"}}},"components":{"schemas":{"User":{"properties":{"id":{"type":"integer"},"name":{"type":"string"}}}}}}""",
            "schema.sql" to "CREATE TABLE users (id INTEGER, name TEXT);",
            "app/build.gradle.kts" to """dependencies { implementation("org.example:library:1.0") }""",
            "app/src/test/HomeTest.kt" to "class HomeTest { fun validates() = HomeScreen() }"
        )
        val source=sourceFingerprint(files)
        val requirement=ContextGraphNode("a".repeat(32),ContextNodeKind.REQUIREMENT,"User screen requirement")
        val test=ContextGraphNode("b".repeat(32),ContextNodeKind.TEST,"Regression test","app/src/test/HomeTest.kt",contentId(files.getValue("app/src/test/HomeTest.kt").toByteArray()))
        val graph=DevelopmentContextGraph(listOf(requirement,test),listOf(ContextGraphLink(test.id,requirement.id,"verifies")))
        val health=HealthSample(1,source,"check",files.size,1,0,mapOf(HealthCheckKind.Build to true,HealthCheckKind.Tests to false),true)
        val record=buildRecord(files,"build","tools",mapOf("build/out" to "a".repeat(64)))
        val first=buildDigitalTwin(files,null,graph,listOf(health),record,emptyList(),emptyList(),"User screen","Build passes",1)
        assertEquals(files.size,first.changed)
        val kinds=first.files.flatMap{it.facts}.map{it.kind}.toSet()
        assertTrue(kinds.containsAll(setOf(TwinKind.SCREEN,TwinKind.NAVIGATION,TwinKind.API,TwinKind.SCHEMA,TwinKind.TEST)))
        assertTrue(first.files.single{it.path=="schema.sql"}.facts.any{it.label.contains("id:INTEGER")})
        assertTrue(first.evidence.any{it.kind==TwinKind.TEST&&it.label.contains("failed")&&it.current})
        assertEquals(graph.links,first.curated.links)
        val decoded=DigitalTwinSnapshot.decode(first.encode())
        val second=buildDigitalTwin(files,decoded,graph,listOf(health),record,emptyList(),emptyList(),"User screen","Build passes",2)
        assertEquals(0,second.changed)
        val changed=files+("schema.sql" to "CREATE TABLE users (id INTEGER, name TEXT, age INTEGER);")
        val third=buildDigitalTwin(changed,second,graph,listOf(health),record,emptyList(),emptyList(),"User screen","Build passes",3)
        assertEquals(1,third.changed)
        assertTrue(third.evidence.any{it.kind==TwinKind.TEST&&it.label.contains("failed")&&!it.current})
        assertTrue(twinRelevant(third,"users schema",third.source).contains("users"))
    }
}
