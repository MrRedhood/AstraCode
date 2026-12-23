package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class StaticSecurityReviewTest {
    @Test fun detectsConcreteReviewSignalsWithLocationsWithoutRawSource() {
        val sources=mapOf(
            "app/src/main/AndroidManifest.xml" to """<manifest>
<application android:debuggable="true" android:usesCleartextTraffic="true">
  <service android:name=".Fixture" android:exported="true"/>
</application>
</manifest>""",
            "app/Main.kt" to """// addJavascriptInterface(not real)
fun test() {
    web.addJavascriptInterface(bridge, "UNIQUE_FIXTURE_RAW")
    database.rawQuery("SELECT * FROM item WHERE id=" + value, null)
    Cipher.getInstance("AES/ECB/PKCS5Padding")
}""",
            "server.py" to "subprocess.run(command, shell=True)\npickle.loads(source)",
            "web/main.js" to "element.innerHTML = userInput;\neval(input);",
            "ignored.bin" to "eval(ignored)"
        )
        val report=scanStaticSecurity(sources)
        assertEquals(4,report.files)
        assertFalse(report.truncated)
        val ids=report.findings.map { it.rule }.toSet()
        assertTrue(ids.containsAll(setOf("ANDROID-DEBUG","ANDROID-CLEARTEXT","ANDROID-EXPORTED","WEBVIEW-BRIDGE",
            "SQL-DYNAMIC","CRYPTO-ECB","PY-SHELL","PY-PICKLE","JS-INNERHTML","JS-EVAL")))
        val bridge=report.findings.single { it.rule=="WEBVIEW-BRIDGE" }
        assertEquals(3,bridge.line)
        assertEquals("app/Main.kt",bridge.path)
        assertFalse(report.toString().contains("UNIQUE_FIXTURE_RAW"))
    }
    @Test fun safeParameterizedAndScopedPatternsDoNotProduceFalseRuleMatches() {
        val data=mapOf("Main.kt" to """db.rawQuery("SELECT * FROM item WHERE id=?", arrayOf(id))
            val crypt = Cipher.getInstance("AES/GCM/NoPadding")
            // addJavascriptInterface(comment)
        ""","manifest.xml" to "<network-security-config><base-config cleartextTrafficPermitted=\"false\"/></network-security-config>")
        assertTrue(scanStaticSecurity(data).findings.isEmpty())
    }
    @Test fun reportsTruncationAndDebugSourcePriority() {
        val report=scanStaticSecurity(mapOf("app/src/debug/AndroidManifest.xml" to "<application android:debuggable=\"true\"/>",
            "source.js" to (1..40).joinToString("\n") { "eval(input);" }))
        assertTrue(report.truncated)
        assertEquals(SecurityRisk.REVIEW,report.findings.single { it.rule=="ANDROID-DEBUG" }.risk)
        assertEquals(30,report.findings.count { it.rule=="JS-EVAL" })
    }
}
