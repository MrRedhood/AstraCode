package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ApiResponseContractTest {
    private val spec = """{"openapi":"3.0.3","servers":[{"url":"https://ignored.example"}],"paths":{"/tasks/{id}":{"get":{"responses":{"200":{"${'$'}ref":"#/components/responses/TaskResult"}}}}},"components":{"responses":{"TaskResult":{"description":"task","content":{"application/json":{"schema":{"${'$'}ref":"#/components/schemas/Task"}}}}},"schemas":{"Task":{"type":"object","required":["id","state"],"additionalProperties":false,"properties":{"id":{"type":"integer","minimum":1},"state":{"type":"string","enum":["open","done"]},"tags":{"type":"array","maxItems":2,"items":{"type":"string","minLength":1}},"note":{"type":"string","nullable":true}}}}}}"""

    private fun validator(raw: String = spec) = ApiResponseContract(raw,"GET","/tasks/{id}",200)

    @Test fun realContractRejectsWrongStatusRequiredAndTypes() {
        val contract = validator()
        assertTrue(contract.verify(200,"""{"id":1,"state":"open","tags":["a"],"note":null}""").passed)
        assertTrue(contract.verify(200,"""{"id":1.0,"state":"done"}""").passed)
        assertFalse(contract.verify(404,"""{"id":1,"state":"done"}""").passed)
        assertFalse(contract.verify(200,"""{"state":"done"}""").passed)
        assertFalse(contract.verify(200,"""{"id":1.5,"state":"closed"}""").passed)
        assertFalse(contract.verify(200,"""{"id":0,"state":"open","extra":"value"}""").passed)
        assertFalse(contract.verify(200,"""{"id":1,"state":"open","tags":[""]}""").passed)
        assertFalse(contract.verify(200,"""{"id":1,"state":"open","tags":["a","b","c"]}""").passed)
    }
    @Test fun unsupportedKeywordAndReferenceCannotProducePass() {
        assertTrue(runCatching { validator(spec.replace("\"minimum\":1","\"format\":\"int32\"")) }.isFailure)
        assertTrue(runCatching { validator(spec.replace("#/components/schemas/Task","https://outside.example/schema")) }.isFailure)
        assertTrue(runCatching { validator(spec.replace("\"minimum\":1","\"minimum\":2,\"maximum\":1")) }.isFailure)
        assertTrue(runCatching { validator(spec.replace("\"note\":{\"type\":\"string\",\"nullable\":true}","\"note\":{\"\$ref\":\"#/components/schemas/Task\"}")) }.isFailure)
    }
    @Test fun strictParsingRejectsNonJsonAndTrailingOrDuplicateFields() {
        val c = validator()
        listOf("""{id:1,"state":"open"}""","""{"id":1,"state":"open",}""",
            """{"id":1,"id":2,"state":"open"}""","""{"id":01,"state":"open"}""",
            """{"id":1,"state":"open"} true""","""{'id':1,'state':'open'}""").forEach {
            assertFalse(it,c.verify(200,it).passed)
        }
        assertTrue(runCatching { ContractJson("[".repeat(60)+"null"+"]".repeat(60)).parse() }.isFailure)
    }
    @Test fun requiredRequestAndResponseAreBothVerified() {
        val c = ApiResponseContract("""{"openapi":"3.0.0","paths":{"/tasks":{"post":{"requestBody":{"required":true,"content":{"application/json":{"schema":{"type":"object","required":["name"],"properties":{"name":{"type":"string","minLength":1}},"additionalProperties":false}}}},"responses":{"201":{"content":{"application/json":{"schema":{"type":"object","required":["id"],"properties":{"id":{"type":"integer"}},"additionalProperties":false}}}}}}}}}""","POST","/tasks",201)
        assertTrue(c.verify(201,"""{"id":1}""","""{"name":"fixture"}""").passed)
        assertFalse(c.verify(201,"""{"id":1}""").passed)
        assertFalse(c.verify(201,"""{"id":1}""","""{"name":""}""").passed)
        assertFalse(c.verify(201,"""{"id":"bad"}""","""{"name":"fixture"}""").passed)
    }
    @Test fun livePathMustMatchDocumentedTemplate() {
        assertTrue(matchesApiContractPath("/tasks/{id}","/tasks/123?q=one"))
        assertFalse(matchesApiContractPath("/tasks/{id}","/users/123"))
        assertFalse(matchesApiContractPath("/tasks/{id}","/tasks/%2Fetc"))
        assertFalse(matchesApiContractPath("/tasks/{id}","/tasks/.."))
        assertFalse(matchesApiContractPath("/tasks/{id}","/tasks/123/more"))
    }
}
