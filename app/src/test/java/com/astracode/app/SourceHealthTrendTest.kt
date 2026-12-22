package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceHealthTrendTest {
    @Test fun preservesOnlyBoundedNumericSamplesInOrder() {
        var data: String? = null
        for (i in 1..18) data = encodeSourceHealth(data, SourceHealthMark(i.toLong(), 8, 2, i, 1, 0))
        val rows = decodeSourceHealth(data)
        assertEquals((18 downTo 7).map(Int::toLong), rows.map { it.checkedAt })
        assertEquals(18, rows.first().maintenanceMarkers)
        assertTrue(data.orEmpty().all { it.isDigit() || it == ',' || it == '\n' })
    }

    @Test fun reportsDirectionAndIgnoresMalformedOrImpossibleRows() {
        val rows = decodeSourceHealth("20,9,3,3,0,2\nmissing\n15,8,2,9,1,0\n18,1,2,0,0,1")
        val changes = sourceHealthDeltas(rows[0], rows[1]).toMap()
        assertEquals(2, rows.size)
        assertEquals(-6, changes["Maintenance markers"])
        assertEquals(-1, changes["Files with conflict markers"])
        assertEquals(2, changes["Dependency warnings"])
    }
}
