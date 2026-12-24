package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class PortableCapsuleTest{
    private fun fixture():PortableCapsule{
        val data=mapOf("entry" to "{}","key" to "a".repeat(64),"history" to "{}","run" to "{}","workbench" to "{}",
            "rules" to "{}","ui" to "{}","checkpoint" to "{}","mission" to "{}",
            "capsule-assets" to encodeCapsuleExtras(mapOf("report.txt" to "Test pass".toByteArray())),
            "capsule-config" to """{"offline-workflows":{},"source-architecture":"host","source-sdk":"36"}""")
        return PortableCapsule(data,byteArrayOf(1,2,3))
    }
    @Test fun portableEncryptionAuthenticatesAndBindsArtifacts(){
        val input=fixture();val pass="fixture-long-password".toCharArray()
        val wrapped=sealPortableCapsule(input,pass)
        assertFalse(String(wrapped,Charsets.ISO_8859_1).contains("Test pass"))
        val recovered=openPortableCapsule(wrapped,pass)
        assertEquals(input.metadata,recovered.metadata);assertArrayEquals(input.encryptedSource,recovered.encryptedSource)
        assertArrayEquals("Test pass".toByteArray(),decodeCapsuleExtras(recovered.metadata.getValue("capsule-assets")).getValue("report.txt"))
        val corrupt=wrapped.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
        assertTrue(runCatching{openPortableCapsule(corrupt,pass)}.isFailure)
        assertTrue(runCatching{openPortableCapsule(wrapped,"wrong-long-password".toCharArray())}.isFailure)
    }
    @Test fun protectedPathsAndUnverifiedDigestsAreRejected(){
        assertTrue(runCatching{encodeCapsuleExtras(mapOf("secret.pem" to byteArrayOf(1,2)))}.isFailure)
        assertTrue(runCatching{encodeCapsuleExtras(mapOf("../report.txt" to byteArrayOf(1,2)))}.isFailure)
        assertTrue(runCatching{decodeCapsuleExtras("""{"report.txt":{"sha":"bad","bytes":"YWJj"}}""")}.isFailure)
        assertTrue(runCatching{encodeCapsuleExtras(mapOf("token.txt" to ("ghp_"+"x".repeat(40)).toByteArray()))}.isFailure)
    }
}
