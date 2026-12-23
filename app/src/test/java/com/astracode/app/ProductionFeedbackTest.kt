package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProductionFeedbackTest {
    private val scope=ProductionScope("sentry.io","fixture","123","production")
    private val issues="""[{"id":"99","shortId":"APP-99","project":{"id":"123"},"status":"unresolved","issueCategory":"error","count":"4","lastSeen":"2026-12-22T12:00:00Z","metadata":{"type":"NullPointerException","value":"private message"},"title":"user@example.com"}]"""
    private val event="""{"projectID":"123","groupID":"99","eventID":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","type":"error","tags":[{"key":"environment","value":"production"}],"user":{"email":"user@example.com"},"entries":[{"type":"exception","data":{"values":[{"type":"NullPointerException","value":"sensitive message","stacktrace":{"frames":[{"inApp":true,"filename":"/private/path/Main.kt","function":"render","lineNo":42,"vars":{"secret":"private"}},{"inApp":false,"filename":"library.kt","function":"run"}]}}]}}]}"""
    @Test fun exactProjectEnvironmentAndOnlyMinimalCrashEvidence()=runBlocking {
        var calls=0
        val reader=ProductionReader(scope,"fixture-key",ProductionTransport{url,token->
            calls++;assertEquals("fixture-key",token);assertEquals("sentry.io",url.host)
            assertEquals("production",url.queryParameter("environment"))
            if(url.encodedPath.endsWith("/issues/")){
                assertEquals("123",url.queryParameter("project"));issues
            }else{assertTrue(url.encodedPath.endsWith("/issues/99/events/latest/"));event}
        })
        val issue=reader.issues(ProductionIssueCategory.CRASH).single()
        val evidence=reader.crash(issue)
        assertEquals(2,calls)
        assertEquals(listOf(ProductionFrame("Main.kt","render",42)),evidence.frames)
        val body=productionTaskBody(scope,issue,evidence,"Reproduce screen")
        assertTrue(body.contains("APP-99"));assertTrue(body.contains("Main.kt:42"))
        listOf("user@example.com","private message","sensitive message","/private/path","library.kt").forEach{assertFalse(body.contains(it))}
        assertTrue(runCatching{parseProductionCrash(scope,issue,event.replace("\"production\"","\"other\""))}.isFailure)
        assertTrue(runCatching{parseProductionIssues(scope,ProductionIssueCategory.CRASH,issues.replace("\"123\"","\"456\""))}.isFailure)
    }
    @Test fun feedbackImportsStableIssueIdentityWithoutRawCustomerMessage() {
        val feedback=issues.replace("\"error\"","\"feedback\"")
        val issue=parseProductionIssues(scope,ProductionIssueCategory.FEEDBACK,feedback).single()
        assertEquals(issue.externalKey(scope),issue.copy(count="5").externalKey(scope))
        assertFalse(productionTaskBody(scope,issue,null,"").contains("user@example.com"))
        assertTrue(productionTaskBody(scope,issue,null,"").contains("Production feedback"))
    }
}
