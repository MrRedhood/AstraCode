package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ApiExplorerTest {
    @Test fun operationsDoNotChooseTheOriginOrExecuteRequests() {
        val spec="""{"openapi":"3.0.0","servers":[{"url":"https://elsewhere.example"}],"paths":{
            "/tasks/{id}":{"get":{"summary":"Find task"},"delete":{"operationId":"remove"}},
            "//elsewhere.example":{"get":{}},"https://elsewhere.example":{"get":{}}}}"""
        assertEquals(listOf(Operation("GET","/tasks/{id}","Find task"),Operation("DELETE","/tasks/{id}","remove")),
            documentedOperations(spec))
        val origin="https://api.example"
        assertEquals("$origin/tasks/2",apiEndpoint(origin,"/tasks/2"))
        for(path in listOf("//private","https://other","/tasks/{id}","/a\\b","/path#frag"))
            assertTrue(runCatching { apiEndpoint(origin,path) }.isFailure)
        assertTrue(runCatching { apiEndpoint("https://127.0.0.1","/") }.isFailure)
    }

    @Test fun typedVariablesArePreserved() {
        val payload=JSONObject(graphqlPayload("query Sample { items { id } }","""{"limit":4}"""))
        assertEquals(4,payload.getJSONObject("variables").getInt("limit"))
        assertTrue(runCatching { graphqlPayload("query","[]") }.isFailure)
        assertTrue(requestSource("https://api.example/tasks","POST").contains("connection.requestMethod = \"POST\""))
    }

    @Test fun localProfileChecksDoNotInvokeBuildCommands() {
        assertTrue("java javac" in probeScript(DevProfile.NATIVE))
        assertTrue("MISSING-sdk" in probeScript(DevProfile.REACT))
        assertTrue("node npm" in probeScript(DevProfile.WEB))
        assertFalse("MISSING-sdk" in probeScript(DevProfile.PYTHON))
        assertFalse("flutter build" in probeScript(DevProfile.FLUTTER))
    }
}
