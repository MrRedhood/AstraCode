package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RenderBackendTest {
    private val service="srv-fixture01"
    private val oldSha="a".repeat(40)
    private val liveSha="b".repeat(40)
    private val nextSha="c".repeat(40)
    private val details="""{"id":"$service","name":"Fixture","type":"web_service","repo":"https://github.com/example/backend","branch":"main","autoDeployTrigger":"off"}"""
    private fun deploy(id:String,sha:String,status:String)="""{"id":"$id","commit":{"id":"$sha"},"status":"$status","createdAt":"2026-12-23T09:00:00Z"}"""
    private val history="""[{"deploy":${deploy("dep-live123",liveSha,"live")}},{"deploy":${deploy("dep-old123",oldSha,"deactivated")}}]"""
    @Test fun exactCommitAndRollbackRequestsVerifyReturnedDeployment()=runBlocking {
        var posts=0;var expected=nextSha;var deployStatusReads=0
        val api=RenderBackendApi(service,"fixture-token",RenderTransport{request,token->
            assertEquals("fixture-token",token);assertEquals("api.render.com",request.url.host)
            when {
                request.method=="POST" && request.url.encodedPath.endsWith("/deploys")->{
                    posts++;assertEquals(nextSha,JSONObject(requireNotNull(request.body)).getString("commitId"))
                    expected=nextSha;deploy("dep-new123",expected,"created")
                }
                request.method=="POST" && request.url.encodedPath.endsWith("/rollback")->{
                    posts++;assertEquals("dep-old123",JSONObject(requireNotNull(request.body)).getString("deployId"))
                    expected=oldSha;deployStatusReads=0;deploy("dep-new123",expected,"created")
                }
                request.url.encodedPath.endsWith("/deploys/dep-new123")->{
                    deployStatusReads++;deploy("dep-new123",expected,if(deployStatusReads==1)"build_in_progress" else "live")
                }
                request.url.encodedPath.endsWith("/deploys")->history
                else->details
            }
        })
        val prior=api.snapshot()
        val first=api.trigger(prior,nextSha)
        val live=awaitRenderDeployment(api,first.id,nextSha,attempts=2,pause={},observe={})
        assertEquals("live",live.status);assertEquals(nextSha,live.commit)
        val old=prior.deployments.single{it.status=="deactivated"}
        val reverted=api.rollback(prior,old)
        assertEquals(oldSha,awaitRenderDeployment(api,reverted.id,oldSha,attempts=2,pause={},observe={}).commit)
        assertEquals(2,posts)
    }
    @Test fun staleBackendOrOngoingDeployBlocksMutation()=runBlocking {
        var posts=0;var newer=false
        val api=RenderBackendApi(service,"fixture-token",RenderTransport{request,_->
            if(request.method=="POST"){posts++;error("Unexpected mutation")}
            if(request.url.encodedPath.endsWith("/deploys")) {
                if(newer)history.replace("live\"","queued\"") else history
            } else details
        })
        val prior=api.snapshot();newer=true
        assertTrue(runCatching{api.trigger(prior,nextSha)}.isFailure)
        assertEquals(0,posts)
    }
}
