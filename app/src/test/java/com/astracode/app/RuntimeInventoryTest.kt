package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class RuntimeInventoryTest {
    @Test fun parsesOnlyKnownLocalObservationsAndNeverAssumesMissingPackage() {
        val report = runtimeInventoryReport("ASTRA_PACKAGE:openjdk-17:17.0.1\nASTRA_BINARY:java\nASTRA_BINARY:malicious\nASTRA_JDK:17\nASTRA_SDK36:yes")
        assertTrue(report.contains("Java 17 · package 17.0.1"))
        assertTrue(report.contains("Java 21 · package not confirmed"))
        assertTrue(report.contains("Commands visible: java"))
        assertTrue(report.contains("SDK36 android.jar: found"))
        assertFalse(report.contains("malicious"))
    }
    @Test fun offlineJdkSwitchOnlySelectsAnInstalledVerifiedCompilerWithoutPackageCommands() {
        val script = selectInstalledJdkScript(17)
        assertTrue(script.contains("java-17-openjdk/bin/javac"))
        assertTrue(script.contains("test -x"))
        assertTrue(script.contains(".astra-jdk"))
        assertFalse(script.contains("pkg install"))
        assertFalse(script.contains("curl"))
        assertTrue(runCatching { selectInstalledJdkScript(99) }.isFailure)
    }
}
