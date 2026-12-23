package com.astracode.app

internal enum class SecurityRisk { HIGH_PRIORITY, REVIEW }
internal data class StaticSecurityFinding(val rule: String,val risk: SecurityRisk,val path: String,val line: Int,val note: String)
internal data class StaticSecurityReport(val files: Int,val findings: List<StaticSecurityFinding>,val truncated: Boolean)
private data class LocalSecurityRule(
    val id: String,val risk: SecurityRisk,val matchesPath: (String)->Boolean,val pattern: Regex,val note: String
)
private fun extensions(vararg values: String): (String)->Boolean = { path -> path.substringAfterLast('.',"").lowercase() in values }
private val javaLike=extensions("kt","java")
private val javascript=extensions("js","mjs","cjs","ts","tsx","jsx")
private val python=extensions("py")
private val manifest: (String)->Boolean={ it.endsWith("/AndroidManifest.xml") || it=="AndroidManifest.xml" }
private val xml=extensions("xml")
private val rules=listOf(
    LocalSecurityRule("ANDROID-CLEARTEXT",SecurityRisk.REVIEW,xml,
        Regex("""(?:android:usesCleartextTraffic|cleartextTrafficPermitted)\s*=\s*["']true["']"""),
        "Cleartext explicitly allowed. Review necessity and production network security policy."),
    LocalSecurityRule("ANDROID-DEBUG",SecurityRisk.HIGH_PRIORITY,manifest,
        Regex("""android:debuggable\s*=\s*["']true["']"""),
        "Explicit debuggable setting. Check release manifest and merged build configuration; debug-only may be intentional."),
    LocalSecurityRule("ANDROID-EXPORTED",SecurityRisk.REVIEW,manifest,
        Regex("""<(?:activity|activity-alias|service|receiver|provider)\b[^>]{0,4000}android:exported\s*=\s*["']true["'][^>]{0,4000}>"""),
        "Exported component. Review callers, permission scope and input validation; exporting alone is not a flaw."),
    LocalSecurityRule("WEBVIEW-BRIDGE",SecurityRisk.REVIEW,javaLike,
        Regex("""\baddJavascriptInterface\s*\("""),
        "Native WebView bridge. Restrict trusted origins and bridge methods; review navigation and content access."),
    LocalSecurityRule("WEBVIEW-FILE-ACCESS",SecurityRisk.HIGH_PRIORITY,javaLike,
        Regex("""(?:setAllowUniversalAccessFromFileURLs\s*\(\s*true\s*\)|allowUniversalAccessFromFileURLs\s*=\s*true)"""),
        "Universal file URL access enabled. Review and disable unnecessary cross-origin access."),
    LocalSecurityRule("WEBVIEW-TLS",SecurityRisk.HIGH_PRIORITY,javaLike,
        Regex("""onReceivedSslError[^{}]{0,600}\{[\s\S]{0,1500}?\.proceed\s*\("""),
        "WebView SSL error callback proceeds. Review certificate checks; never bypass validation for production."),
    LocalSecurityRule("TLS-HOSTNAME-ALLOW",SecurityRisk.HIGH_PRIORITY,javaLike,
        Regex("""(?i)hostnameVerifier\s*(?:=|\()\s*(?:HostnameVerifier\s*)?\{[^{}]{0,300}?->\s*true\s*}"""),
        "Hostname verification appears unconditional. Use platform TLS verification."),
    LocalSecurityRule("TLS-TRUST-EMPTY",SecurityRisk.HIGH_PRIORITY,javaLike,
        Regex("""checkServerTrusted\s*\([^)]{0,500}\)\s*(?:throws\s+[^{}]{1,100})?\s*\{\s*}"""),
        "Empty server certificate trust callback. Review platform trust and certificate validation."),
    LocalSecurityRule("ANDROID-WORLD-FILE",SecurityRisk.HIGH_PRIORITY,javaLike,
        Regex("""\bMODE_WORLD_(?:READABLE|WRITEABLE|WRITABLE)\b"""),
        "World-accessible file mode. Keep private data private; use scoped providers if sharing is necessary."),
    LocalSecurityRule("SQL-DYNAMIC",SecurityRisk.REVIEW,{javaLike(it)||javascript(it)},
        Regex("""\b(?:rawQuery|execSQL|executeQuery|executeUpdate|query)\s*\(\s*["'][^"'\n]{0,1000}["']\s*\+"""),
        "SQL-like string concatenation at a query API. Review input provenance and use bound parameters for values."),
    LocalSecurityRule("PY-SQL-FSTRING",SecurityRisk.REVIEW,python,
        Regex("""\.execute\s*\(\s*f["']"""),
        "Interpolated Python SQL-like execution. Review whether untrusted values can enter the query; use bound parameters."),
    LocalSecurityRule("PY-SHELL",SecurityRisk.REVIEW,python,
        Regex("""\bsubprocess\.(?:run|Popen|call|check_call|check_output)\s*\([^)]{0,1500}\bshell\s*=\s*True\b"""),
        "Explicit shell invocation. Review command input and prefer argument arrays for untrusted values."),
    LocalSecurityRule("PY-PICKLE",SecurityRisk.REVIEW,python,
        Regex("""\bpickle\.(?:load|loads)\s*\("""),
        "Pickle deserialization. Do not load untrusted serialized objects."),
    LocalSecurityRule("JS-EVAL",SecurityRisk.REVIEW,javascript,
        Regex("""(?:\beval\s*\(|\bnew\s+Function\s*\()"""),
        "Dynamic JavaScript execution. Review input origin; avoid evaluating untrusted data."),
    LocalSecurityRule("JS-INNERHTML",SecurityRisk.REVIEW,javascript,
        Regex("""\.innerHTML\s*="""),
        "HTML injection sink. Prefer text APIs or appropriate trusted sanitization for untrusted content."),
    LocalSecurityRule("CRYPTO-ECB",SecurityRisk.HIGH_PRIORITY,javaLike,
        Regex("""Cipher\.getInstance\s*\(\s*["'][^"'\n]{0,40}/ECB/"""),
        "ECB cipher mode. Review confidentiality and authenticated-encryption requirements.")
)

/** Bounded lexical review only; never runs source, follows URLs, or reports raw matching text. */
internal fun scanStaticSecurity(files: Map<String,String>): StaticSecurityReport {
    val results=mutableListOf<StaticSecurityFinding>()
    var scanned=0
    var total=0L
    var truncated=false
    for ((path,source) in files.toSortedMap()) {
        if (scanned>=1000 || source.length>524288 || total+source.length>2*1024*1024) {
            truncated=true; continue
        }
        val selected=rules.filter { it.matchesPath(path) }
        if(selected.isEmpty()) continue
        scanned++
        total+=source.length
        val lineStarts=mutableListOf(0)
        source.forEachIndexed { index,ch -> if(ch=='\n')lineStarts+=index+1 }
        selected.forEach { rule ->
            var count=0
            val seenLines=hashSetOf<Int>()
            for (match in rule.pattern.findAll(source)) {
                val lineIndex=lineStarts.binarySearch(match.range.first).let { if(it>=0)it else -it-2 }
                val start=lineStarts[lineIndex]
                val text=source.substring(start,match.range.first).trimStart()
                // Skip simple line comments only. Other comments and strings can yield review findings.
                if(text.startsWith("//") || text.startsWith("#") || text.startsWith("<!--")) continue
                if(!seenLines.add(lineIndex)) continue
                if(count>=30 || results.size>=500) { truncated=true; break }
                count++
                val risk=if(rule.id=="ANDROID-DEBUG" && "/src/debug/" in "/$path") SecurityRisk.REVIEW else rule.risk
                results+=StaticSecurityFinding(rule.id,risk,cleaned(path).take(240),lineIndex+1,rule.note)
            }
        }
    }
    return StaticSecurityReport(scanned,results.sortedWith(compareBy<StaticSecurityFinding> { it.risk.ordinal }.thenBy { it.path }.thenBy { it.line }.thenBy { it.rule }),truncated)
}
