package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PlayInternalDraftTest {
    private val priorRaw="""{"track":"internal","releases":[{"name":"Old","versionCodes":["1"],"status":"completed","releaseNotes":[{"language":"en-US","text":"Old notes"}]}]}"""
    @Test fun draftPreservesExistingReleasesAndRejectsOtherTrackOrActiveDraft() {
        val prior=parsePlayTrack(priorRaw)
        val next=parsePlayTrack(prior.draft(2,"New draft"))
        assertTrue(next.containsExactDraft(prior,2))
        assertEquals(prior.releases.single(),next.releases.first())
        assertTrue(runCatching{next.draft(3,"Another")}.isFailure)
        assertTrue(runCatching{parsePlayTrack(priorRaw.replace("internal","production"))}.isFailure)
        assertTrue(runCatching{parsePlayTrack("""{"track":"internal","releases":"malformed"}""")}.isFailure)
    }
    @Test fun exactApiWorkflowUploadsBundleAndCommitsDraftOnlyWithReviewGuard()=runBlocking {
        val file=File.createTempFile("play-test-",".aab");file.writeBytes(byteArrayOf(1,2,3))
        val hash=contentId(file.readBytes())
        var track=priorRaw
        val calls=mutableListOf<String>()
        val transport=PlayTransport{request,token->
            assertEquals("fixture-token",token)
            assertEquals("androidpublisher.googleapis.com",request.url.host)
            assertFalse(request.url.encodedPath.contains("/production"))
            calls+=request.method+" "+request.url.encodedPath
            when {
                request.url.encodedPath.endsWith("/edits")->"""{"id":"edit-1","expiryTimeSeconds":"9999999999"}"""
                request.url.encodedPath.endsWith("/bundles")->{
                    assertEquals(file,request.artifact);assertEquals("media",request.url.queryParameter("uploadType"))
                    """{"versionCode":2,"sha256":"$hash"}"""
                }
                request.url.encodedPath.endsWith("/tracks/internal")->{
                    if(request.method=="PUT")track=requireNotNull(request.json)
                    track
                }
                request.url.encodedPath.endsWith(":validate")->"""{"id":"edit-1"}"""
                request.url.encodedPath.endsWith(":commit")->{
                    assertEquals("true",request.url.queryParameter("changesNotSentForReview"))
                    assertEquals("ERROR_IF_IN_REVIEW",request.url.queryParameter("changesInReviewBehavior"))
                    """{"id":"edit-1"}"""
                }
                else->error("Unexpected Play request")
            }
        }
        try {
            val api=PlayInternalDraftApi("com.astra.fixture","fixture-token",transport)
            val edit=api.create();val prior=api.track(edit.id)
            assertEquals(PlayBundle(2,hash),api.upload(edit.id,file))
            val draft=api.stage(edit.id,prior,2,"New draft")
            api.validate(edit.id)
            assertTrue(calls.none{it.endsWith(":commit")})
            assertEquals("edit-1",api.commitDraft(edit.id,draft,2))
            assertEquals(1,calls.count{it.endsWith(":commit")})
        } finally {file.delete()}
    }
}
