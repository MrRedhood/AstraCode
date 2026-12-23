package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class AdvisoryWatchTest {
    private val first=AdvisoryCoordinate("org.example:one","1.0")
    private val second=AdvisoryCoordinate("org.example:two","2.0")

    @Test fun approvedScopeChangePausesBeforeAnyNetworkQuery() = runBlocking {
        val watch=AdvisoryWatch(listOf(first))
        val paused=checkAdvisoryScope(watch,listOf(first,second),1000) {
            error("Unapproved coordinate sent")
        }
        assertTrue(paused.paused)
        assertEquals(0L,paused.lastAttempt)
        assertEquals(paused,AdvisoryWatch.decode(paused.encode()))
        val checked=checkAdvisoryScope(watch,listOf(first),1000) { uses ->
            assertEquals(listOf(LibraryUse("",first.artifact,first.version)),uses)
            "first response"
        }
        assertEquals(1000L,checked.lastSuccess)
        assertFalse(checked.due(1000+TimeUnit.HOURS.toMillis(23)))
        assertTrue(checked.due(1000+TimeUnit.HOURS.toMillis(24)))
        val changed=checkAdvisoryScope(checked,listOf(first),1000+TimeUnit.HOURS.toMillis(24)) { "changed response" }
        assertTrue(changed.status.contains("changed"))
        assertEquals(changed,AdvisoryWatch.decode(changed.encode()))
    }

    @Test fun coordinatesAreDeterministicAndDynamicOrSnapshotExcluded() {
        val rows=listOf(LibraryUse("build.gradle",second.artifact,second.version),LibraryUse("build.gradle",first.artifact,first.version),
            LibraryUse("other.gradle",first.artifact,first.version),LibraryUse("build.gradle","org.example:dynamic","1.+"),
            LibraryUse("build.gradle","org.example:snapshot","1-SNAPSHOT"))
        assertEquals(listOf(first,second),advisoryCoordinates(rows))
    }

    @Test fun paginationRequestsOnlyOriginalCoordinatesAndReportsRemainingCoverage() {
        fun result(id:String?,token:String?=null):JSONObject=JSONObject().apply {
            if(id!=null)put("vulns",JSONArray().put(JSONObject().put("id",id).put("modified","2020-01-01T00:00:00Z")))
            if(token!=null)put("next_page_token",token)
        }
        var calls=0
        val looked=lookupOsv(listOf(first,second)) { query ->
            calls++
            when(calls) {
                1 -> {
                    assertEquals(listOf(OsvRequest(first),OsvRequest(second)),query)
                    JSONObject().put("results",JSONArray().put(result("CVE-TEST-1","p1")).put(result(null)))
                }
                2 -> {
                    assertEquals(listOf(OsvRequest(first,"p1")),query)
                    JSONObject().put("results",JSONArray().put(result("CVE-TEST-2","p2")))
                }
                else -> {
                    assertEquals(listOf(OsvRequest(first,"p2")),query)
                    JSONObject().put("results",JSONArray().put(result("CVE-TEST-3","p3")))
                }
            }
        }
        assertEquals(3,calls)
        assertEquals(setOf("CVE-TEST-1","CVE-TEST-2","CVE-TEST-3"),looked.items.getValue(first).keys)
        assertEquals(setOf(first),looked.incomplete)
        assertTrue(looked.items.getValue(second).isEmpty())
    }
}
