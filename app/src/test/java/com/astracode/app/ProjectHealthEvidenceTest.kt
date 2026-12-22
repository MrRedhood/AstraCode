package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ProjectHealthEvidenceTest {
    private fun sample(at: Long, source: String, profile: String, build: Boolean, tests: Boolean) =
        HealthSample(at,source,profile,3,2,0,mapOf(HealthCheckKind.Build to build,HealthCheckKind.Tests to tests))

    @Test fun historyComparesOnlyEquivalentCheckProfilesAndKeepsFailures() {
        val first = sample(100,"a","contract", true, false)
        val other = sample(150,"b","different", true, false)
        val last = sample(200,"c","contract", false,true)
        val history = newerHealth(listOf(other,first),last)
        assertEquals(history,readHealth(encodeHealth(history)))
        assertEquals(listOf(HealthCheckKind.Build) to listOf(HealthCheckKind.Tests),healthChanges(history))
        assertNull(healthChanges(listOf(other,first)))
        assertTrue(readHealth("invalid").isEmpty())
        assertEquals(12,(1..15).fold(emptyList<HealthSample>()) { acc, i ->
            newerHealth(acc, sample(i.toLong(), "src", "contract", true, true))
        }.size)
    }
}
