package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CiInvestigatorTest {
    private val repo=CiRepository("fixture","repo","main")
    private val sha="a".repeat(40)
    private fun run(id:Int,number:Int,workflow:Int,conclusion:String)=
        """{"id":$id,"run_attempt":1,"workflow_id":$workflow,"run_number":$number,"name":"Build","head_sha":"$sha","head_branch":"main","status":"completed","conclusion":"$conclusion"}"""
    @Test fun latestSuccessMasksOlderFailureAndStrictBranchIsRequired() {
        val raw="""{"workflow_runs":[${run(1,1,100,"failure")},${run(2,2,100,"success")},${run(3,2,200,"failure")}]}"""
        assertEquals(listOf(3L),parseCiRuns(repo,raw).map{it.id})
        assertTrue(runCatching{parseCiRuns(repo,raw.replace("main","other"))}.isFailure)
    }
    @Test fun readsExactFailedStepAndNeverForwardsTokenToSignedArtifactHost()=runBlocking {
        val runs="""{"workflow_runs":[${run(3,2,200,"failure")}]}"""
        val jobs="""{"total_count":1,"jobs":[{"id":44,"run_id":3,"head_sha":"$sha","name":"Android","conclusion":"failure","steps":[{"number":2,"name":"Compile","conclusion":"failure"}]}]}"""
        var calls=0
        val client=CiInvestigator(repo,"fixture-token",CiTransport{url,key,_->
            calls++
            when {
                url.host=="api.github.com" && url.encodedPath.endsWith("actions/runs") -> {
                    assertEquals("fixture-token",key);assertEquals("main",url.queryParameter("branch"));CiResponse(200,runs)
                }
                url.encodedPath.endsWith("/attempts/1/jobs")->{
                    assertEquals("fixture-token",key);CiResponse(200,jobs)
                }
                url.encodedPath.endsWith("/jobs/44/steps/2/logs")->{
                    assertEquals("fixture-token",key);CiResponse(302,"","https://fixture.blob.core.windows.net/logs?signature=fixture")
                }
                else->{
                    assertEquals("fixture.blob.core.windows.net",url.host);assertNull(key)
                    CiResponse(200,"e: MainActivity.kt:20 Unresolved reference\nError: password=secret\nFAILURE: compilation failed")
                }
            }
        })
        val incident=client.inspect(client.failures().single())
        assertEquals(4,calls)
        assertTrue(incident.report().contains("MainActivity.kt:20"))
        assertFalse(incident.report().contains("password=secret"))
        assertTrue(incident.incomplete)
        assertTrue(runCatching{parseCiJobs(incident.run,jobs.replace(sha,"b".repeat(40)))}.isFailure)
    }
}
