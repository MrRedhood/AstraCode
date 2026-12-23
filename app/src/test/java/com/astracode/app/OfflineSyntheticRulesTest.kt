package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class OfflineSyntheticRulesTest{
    @Test fun configurableSchemaAndSeedStayDeterministic(){
        val rules=listOf(OfflineSyntheticField("age",OfflineSyntheticKind.INTEGER,21,30),
            OfflineSyntheticField("email",OfflineSyntheticKind.EMAIL),
            OfflineSyntheticField("total",OfflineSyntheticKind.DECIMAL,125,450),
            OfflineSyntheticField("valid",OfflineSyntheticKind.BOOLEAN),
            OfflineSyntheticField("role",OfflineSyntheticKind.CHOICE,choices=listOf("reader","admin")))
        val a=syntheticOfflineRows(17,100,rules)
        assertEquals(a,syntheticOfflineRows(17,100,rules))
        assertNotEquals(a,syntheticOfflineRows(18,100,rules))
        assertTrue(a.rows.all{it[0].toInt() in 21..30 && it[1].endsWith("@example.invalid") && it[2].toDouble() in 1.25..4.50 && it[3] in setOf("true","false") && it[4] in setOf("reader","admin")})
        val csv=offlineCsv(offlineCsvText(a))
        assertEquals(a.columns,csv.columns);assertEquals(a.rows,csv.rows)
        assertTrue(offlineJsonText(a).contains("\"age\": "))
        assertTrue(ContractJson(offlineJsonText(a)).parse() is List<*>)
        assertTrue(runCatching{syntheticOfflineRows(17,201,rules)}.isFailure)
        assertTrue(runCatching{syntheticOfflineRows(17,2,rules+rules.first())}.isFailure)
    }
}
