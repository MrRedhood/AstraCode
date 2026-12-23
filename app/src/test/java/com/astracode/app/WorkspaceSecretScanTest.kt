package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class WorkspaceSecretScanTest {
    @Test fun scansCredentialPatternsLocallyWithoutRetainingValuesOrReadingSigningMaterial() {
        val fake = "sk-" + "A".repeat(25)
        val keyFile = "API_TOKEN=$fake"
        val files = mapOf(".env" to keyFile,"app/Main.kt" to "val example = \"$fake\"",
            "release.keystore" to fake,"node_modules/ignore.js" to fake,"huge.txt" to fake,"README.md" to "normal")
        val read = mutableListOf<String>()
        val candidates = files.mapValues { if (it.key == "huge.txt") 99_000L else it.value.toByteArray().size.toLong() }
        val scan = scanSecretCandidates(candidates) { path -> read += path; files[path] }
        assertEquals(3,scan.checked)
        assertEquals(1,scan.skipped)
        assertEquals(listOf(".env","app/Main.kt"),scan.findings.map { it.displayPath })
        assertFalse(scan.report().contains(fake))
        assertFalse(scan.report().contains("API_TOKEN"))
        assertFalse("release.keystore" in read || "node_modules/ignore.js" in read || "huge.txt" in read)
    }
    @Test fun rejectsTraversalAndDisclosesUnscannedFilesAndWithholdsCredentialLikeNames() {
        val fake = "sk-" + "B".repeat(25)
        val contents = "val key = \"$fake\""
        val scan = scanSecretCandidates(mapOf("$fake.txt" to contents.length.toLong(),"../escape.txt" to 10L,
            "unreadable.txt" to 10L)) { path -> if (path.endsWith("unreadable.txt")) null else contents }
        assertEquals(1,scan.checked)
        assertEquals(1,scan.skipped)
        assertTrue(scan.report().contains("path withheld"))
        assertFalse(scan.report().contains(fake))
    }
}
