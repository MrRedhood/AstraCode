package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class LicensePolicyTest {
    private val allowed = parseLicensePolicy("MIT, Apache-2.0")

    @Test fun classifiesChoicesAndConjunctionsWithoutLegalClaim() {
        assertEquals(LicenseVerdict.MATCH,classifyLicense("MIT AND Apache-2.0",allowed))
        assertEquals(LicenseVerdict.OUTSIDE_POLICY,classifyLicense("MIT AND GPL-3.0-only",allowed))
        assertEquals(LicenseVerdict.ALLOWED_OPTION,classifyLicense("MIT OR GPL-3.0-only",allowed))
        assertEquals(LicenseVerdict.OUTSIDE_POLICY,classifyLicense("(MIT OR Apache-2.0) AND GPL-3.0-only",allowed))
        assertEquals(LicenseVerdict.ALLOWED_OPTION,classifyLicense("GPL-3.0-only AND MIT OR Apache-2.0",allowed))
        assertEquals(LicenseVerdict.UNKNOWN,classifyLicense("GPL-2.0-only WITH Classpath-exception-2.0",allowed))
        assertEquals(LicenseVerdict.UNKNOWN,classifyLicense("LicenseRef-Private",allowed))
        assertEquals(LicenseVerdict.UNKNOWN,classifyLicense("NONE OR MIT",allowed))
        assertEquals(LicenseVerdict.UNKNOWN,classifyLicense("MIT OR",allowed))
        assertEquals(LicenseVerdict.UNKNOWN,classifyLicense("MIT;Apache-2.0",allowed))
    }
    @Test fun cyclonedxRecursionAndNoLicenseRemainVisible() {
        val raw="""{"bomFormat":"CycloneDX","specVersion":"1.7","components":[
            {"name":"allowed","licenses":[{"license":{"id":"MIT"}}],"components":[{"name":"unknown"}]},
            {"name":"choice","licenses":[{"expression":"GPL-3.0-only OR MIT"}]},
            {"name":"outside","licenses":[{"license":{"id":"GPL-3.0-only"}}]},
            {"name":"ambiguous","licenses":[{"license":{"id":"MIT"}},{"license":{"id":"Apache-2.0"}}]},
            {"name":"custom","licenses":[{"license":{"name":"Unknown"}}]}]}"""
        val result=licenseInventory(raw,allowed).findings.associate { it.component to it.verdict }
        assertEquals(6,result.size)
        assertEquals(LicenseVerdict.MATCH,result["allowed"])
        assertEquals(LicenseVerdict.UNKNOWN,result["unknown"])
        assertEquals(LicenseVerdict.ALLOWED_OPTION,result["choice"])
        assertEquals(LicenseVerdict.OUTSIDE_POLICY,result["outside"])
        assertEquals(LicenseVerdict.UNKNOWN,result["ambiguous"])
        assertEquals(LicenseVerdict.UNKNOWN,result["custom"])
    }
    @Test fun spdxDeclaredVsConcludedNeverSilentlyDiscardsDisagreement() {
        val raw="""{"spdxVersion":"SPDX-2.3","packages":[
            {"name":"declared","licenseConcluded":"NOASSERTION","licenseDeclared":"MIT"},
            {"name":"different","licenseConcluded":"MIT","licenseDeclared":"GPL-3.0-only"},
            {"name":"none","licenseDeclared":"NOASSERTION"}]}"""
        val result=licenseInventory(raw,allowed).findings.associate { it.component to it.verdict }
        assertEquals(LicenseVerdict.MATCH,result["declared"])
        assertEquals(LicenseVerdict.UNKNOWN,result["different"])
        assertEquals(LicenseVerdict.UNKNOWN,result["none"])
        assertTrue(runCatching { licenseInventory("""{"spdxVersion":"SPDX-3.0","packages":[]}""",allowed) }.isFailure)
    }
}
