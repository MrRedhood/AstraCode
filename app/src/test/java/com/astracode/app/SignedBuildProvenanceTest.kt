package com.astracode.app

import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SignedBuildProvenanceTest{
    @Test fun actualSignatureRejectsPayloadAndKeySubstitution(){
        val gen=KeyPairGenerator.getInstance("EC").apply{initialize(ECGenParameterSpec("secp256r1"))}
        val key=gen.generateKeyPair();val other=gen.generateKeyPair()
        val digest="a".repeat(64)
        val record=buildRecord(mapOf("Main.kt" to "fun main(){}"),"build && test","JDK 17",mapOf("build/out.bin" to digest))
        val statement=observedBuildStatement(record)
        assertEquals("https://in-toto.io/Statement/v1",JSONObject(statement).getString("_type"))
        val raw=signObservedProvenance(statement,key.private,key.public)
        val trusted=verifyObservedProvenance(raw,provenanceKeyId(key.public))
        assertTrue(trusted.trusted);assertEquals(listOf(ProvenanceSubject("build/out.bin",digest)),trusted.subjects)
        assertFalse(verifyObservedProvenance(raw).trusted)
        assertTrue(runCatching{verifyObservedProvenance(raw,provenanceKeyId(other.public))}.isFailure)
        val doc=JSONObject(raw)
        doc.getJSONObject("envelope").put("payload",Base64.getEncoder().encodeToString(statement.replace(digest,"b".repeat(64)).toByteArray()))
        assertTrue(runCatching{verifyObservedProvenance(doc.toString())}.isFailure)
        val substitution=signObservedProvenance(statement,other.private,other.public)
        assertTrue(runCatching{verifyObservedProvenance(substitution,provenanceKeyId(key.public))}.isFailure)
    }
    @Test fun statementRequiresRealArtifactDigestAndSafePath(){
        val base=buildRecord(emptyMap(),"test","tool",mapOf("build/out.bin" to "not-digest"))
        assertTrue(runCatching{observedBuildStatement(base)}.isFailure)
        assertTrue(runCatching{observedBuildStatement(base+("Outputs" to "../secret · "+"a".repeat(64)))}.isFailure)
    }
}
