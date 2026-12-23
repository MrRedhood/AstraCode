package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class DeviceProvenanceKeyUiTest{
    @Test fun realAndroidKeystoreSignsAndRetainsDedicatedIdentity(){
        val key=deviceProvenanceKey()
        val fingerprint=provenanceKeyId(key.public)
        assertEquals(fingerprint,existingDeviceProvenanceFingerprint())
        assertNull("Private key must not be exportable",key.private.encoded)
        val record=buildRecord(mapOf("fixture.kt" to "val fixture=1"),"test","fixture runtime",mapOf("build/fixture" to "f".repeat(64)))
        val raw=signObservedProvenance(observedBuildStatement(record),key.private,key.public)
        val same=deviceProvenanceKey()
        assertEquals(fingerprint,provenanceKeyId(same.public))
        assertTrue(verifyObservedProvenance(raw,provenanceKeyId(same.public)).trusted)
    }
}
