package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ResolvedAdvisoryWatchTest{
    @Test fun actualResolvedInventoryIncludesSelectedTransitiveVersionsNotRequestedOrProjectModules()=runBlocking{
        val report="""
$SBOM_BEGIN
releaseRuntimeClasspath - Runtime
+--- com.acme:base:1.0 -> 2.0
|    \--- com.acme:child:3.1
\--- project :local
     \--- com.acme:child:3.1 (*)

BUILD SUCCESSFUL in 1s
$SBOM_END
        """.trimIndent()
        val inventory=parseResolvedGradleInventory(report,"app","releaseRuntimeClasspath")
        val chosen=resolvedAdvisoryCoordinates(inventory)
        assertEquals(listOf(AdvisoryCoordinate("com.acme:base","2.0"),AdvisoryCoordinate("com.acme:child","3.1")),chosen)
        val pin=ResolvedAdvisoryPin("app","releaseRuntimeClasspath","a".repeat(64),contentId(report.toByteArray()),1L)
        val watch=AdvisoryWatch(chosen,resolution=pin)
        assertEquals(watch,AdvisoryWatch.decode(watch.encode()))
        var requests=0
        val paused=checkResolvedAdvisoryScope(watch,"b".repeat(64),10L){requests++;"unexpected"}
        assertTrue(paused.paused);assertEquals(0,requests)
        val fresh=checkResolvedAdvisoryScope(watch,pin.sourceHash,10L){uses->
            requests++
            assertEquals(chosen,fixedAdvisoryCoordinates(uses))
            "verified exact responses"
        }
        assertEquals(1,requests);assertEquals("verified exact responses",fresh.report)
        checkResolvedAdvisoryScope(fresh,pin.sourceHash,20L){requests++;"unexpected"}
        assertEquals(1,requests)
    }
    @Test fun boundedOsvBatchesNeverOmitApprovedResolvedCoordinates(){
        val coords=(1..205).map{AdvisoryCoordinate("demo:lib"+it,"1.0")}
        val batches=mutableListOf<Int>()
        val seen=mutableListOf<AdvisoryCoordinate>()
        val result=lookupOsvBatches(coords){page->
            batches+=page.size;seen+=page.map{it.coordinate}
            JSONObject().put("results",JSONArray(page.map{JSONObject()}))
        }
        assertEquals(listOf(100,100,5),batches)
        assertEquals(coords,seen)
        assertEquals(coords.toSet(),result.items.keys)
        assertTrue(result.incomplete.isEmpty())
    }
}
