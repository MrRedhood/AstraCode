package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class VaultHistoryTest{
    @Test fun rollingHistoryIsBoundedAndNoDuplicateCapture(){
        var rows=emptyMap<String,String>()
        for(i in 1..4)rows=appendVaultVersion(rows,mapOf("src/main.kt" to "fun x() = "+i),i.toLong())
        val versions=decodeVaultHistory(rows)
        assertEquals(listOf(4L,3L,2L),versions.map{it.created})
        assertEquals(rows,appendVaultVersion(rows,versions.first().sources,100L))
    }
    @Test fun restoreOnlyOneExistingSnapshotFile(){
        val historical=VaultVersion(10,mapOf("src/a.kt" to "fun a() = 1","src/b.kt" to "fun b() = 2"))
        assertEquals(Revision("src/a.kt","fun a() = 0","fun a() = 1"),vaultVersionRestore("src/a.kt","fun a() = 0",historical))
        assertNull(vaultVersionRestore("src/a.kt","fun a() = 1",historical))
        assertTrue(runCatching{vaultVersionRestore("src/c.kt",null,historical)}.isFailure)
        assertTrue(runCatching{appendVaultVersion(emptyMap(),mapOf("../outside.kt" to "fun x()=1"),1L)}.isFailure)
    }
    @Test fun scheduleAndDuplicates(){
        assertTrue(vaultReadAllowed(true,true,false,false))
        assertFalse(vaultReadAllowed(true,false,false,false))
        assertFalse(vaultReadAllowed(false,true,false,false))
        assertFalse(vaultReadAllowed(true,true,true,false))
        assertFalse(vaultReadAllowed(true,true,false,true))
        assertTrue(vaultDue(null,100,15))
        assertFalse(vaultDue(100,99,15))
        assertFalse(vaultDue(100,900_099,15))
        assertTrue(vaultDue(100,900_100,15))
        val groups=vaultDuplicates(mapOf("a.kt" to "hello","b.kt" to "hello","c.kt" to "world","d.kt" to "","e.kt" to ""))
        assertEquals(listOf(VaultDuplicate(listOf("a.kt","b.kt"),5,5L)),groups)
    }
}
