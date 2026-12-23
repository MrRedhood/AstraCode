package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class DiagnosticAdviceTest {
    @Test fun crashFramesLinkOnlyToKnownPathsAndKeepAmbiguousNamesVisible() {
        val paths = setOf("app/src/One.kt","lib/src/One.kt","src/views/Panel.ts")
        assertEquals(listOf("app/src/One.kt" to 4,"lib/src/One.kt" to 4),
            crashLocations("at example.run(One.kt:4)",paths))
        assertEquals(listOf("lib/src/One.kt" to 7),crashLocations("at /private/build/lib/src/One.kt:7",paths))
        assertEquals(listOf("src/views/Panel.ts" to 12),crashLocations("at view (views/Panel.ts:12:8)",paths))
        assertTrue(crashLocations("../One.kt:5",paths).isEmpty())
        assertTrue(crashLocations("/elsewhere/Unrelated.kt:12",paths).isEmpty())
        assertTrue(crashLocations("One.kt:0",paths).isEmpty())
        assertTrue(requireNotNull(diagnosticAdvice("java.lang.NullPointerException")).contains("null value"))
    }

    @Test fun recognizedErrorsProvideLocalScopedChecksWithoutAutoActions() {
        assertTrue(requireNotNull(diagnosticAdvice("Unresolved reference: Widget")).contains("import"))
        assertTrue(requireNotNull(diagnosticAdvice("Type mismatch: String required")).contains("declared type"))
        assertTrue(requireNotNull(diagnosticAdvice("HTTP status code 429")).contains("throttling"))
        assertTrue(requireNotNull(diagnosticAdvice("Invalid API key")).contains("Do not paste a key"))
        assertTrue(requireNotNull(diagnosticAdvice("403 Forbidden")).contains("permissions"))
        assertNull(diagnosticAdvice("Something went wrong"))
        assertNull(diagnosticAdvice("Build failed at line 429"))
    }
}
