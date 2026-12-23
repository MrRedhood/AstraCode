package com.astracode.app

import java.util.Locale

internal enum class LicenseVerdict { MATCH, ALLOWED_OPTION, OUTSIDE_POLICY, UNKNOWN }
internal data class LicenseFinding(val component: String, val expression: String, val verdict: LicenseVerdict, val evidence: String)
internal data class LicenseCheck(val findings: List<LicenseFinding>, val inventory: String)
internal val starterLicensePolicy = "MIT, Apache-2.0, BSD-2-Clause, BSD-3-Clause, ISC, 0BSD, Zlib"
private val licenseId = Regex("[A-Za-z0-9][A-Za-z0-9.+-]{0,99}")

internal fun parseLicensePolicy(raw: String): Set<String> {
    require(raw.length <= 2000) { "License policy is too long." }
    val ids = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    require(ids.isNotEmpty() && ids.size <= 100 && ids.all { it.matches(licenseId) &&
        !it.equals("NONE",true) && !it.equals("NOASSERTION",true) && !it.startsWith("LicenseRef-",true) &&
        !it.endsWith("+") && it !in setOf("AND","OR","WITH") }) { "Use comma-separated exact SPDX license identifiers." }
    return ids.map { it.lowercase(Locale.ROOT) }.toSet()
}

/** SPDX 2.x expression policy review, not a legal determination. Unknown syntax/exception is never auto-approved. */
internal fun classifyLicense(expression: String, allowed: Set<String>): LicenseVerdict {
    if (expression.length !in 1..1000) return LicenseVerdict.UNKNOWN
    val raw = expression.trim()
    val tokenPattern = Regex("[A-Za-z0-9][A-Za-z0-9.+:-]*|[()]")
    val tokens = tokenPattern.findAll(raw).map { it.value }.toList()
    if (tokens.isEmpty() || tokens.size > 100 || raw.replace(Regex("\\s+"),"") != tokens.joinToString("")) return LicenseVerdict.UNKNOWN
    if (tokens.any { it.equals("NONE",true) || it.equals("NOASSERTION",true) }) return LicenseVerdict.UNKNOWN
    class Parser {
        var index = 0
        var visited = 0
        fun next() = tokens.getOrNull(index)
        fun take(value: String): Boolean = if (next() == value) { index++; true } else false
        fun primary(depth: Int): LicenseVerdict {
            require(depth <= 20 && ++visited <= 100)
            if (take("(")) {
                val value = or(depth + 1)
                require(take(")"))
                return value
            }
            val id = next() ?: error("missing license")
            require(id !in setOf("AND","OR","WITH","(",")"))
            index++
            if (take("WITH")) {
                val exception = next() ?: error("missing exception")
                require(exception.matches(licenseId) && exception !in setOf("AND","OR","WITH"))
                index++
                return LicenseVerdict.UNKNOWN
            }
            if (id.equals("NONE",true) || id.equals("NOASSERTION",true) ||
                id.startsWith("LicenseRef-",true) || ':' in id || id.endsWith("+") || !id.matches(licenseId))
                return LicenseVerdict.UNKNOWN
            return if (id.lowercase(Locale.ROOT) in allowed) LicenseVerdict.MATCH else LicenseVerdict.OUTSIDE_POLICY
        }
        fun and(depth: Int): LicenseVerdict {
            var result = primary(depth)
            while (take("AND")) {
                val right = primary(depth)
                result = when {
                    result == LicenseVerdict.OUTSIDE_POLICY || right == LicenseVerdict.OUTSIDE_POLICY -> LicenseVerdict.OUTSIDE_POLICY
                    result == LicenseVerdict.UNKNOWN || right == LicenseVerdict.UNKNOWN -> LicenseVerdict.UNKNOWN
                    result == LicenseVerdict.ALLOWED_OPTION || right == LicenseVerdict.ALLOWED_OPTION -> LicenseVerdict.ALLOWED_OPTION
                    else -> LicenseVerdict.MATCH
                }
            }
            return result
        }
        fun or(depth: Int): LicenseVerdict {
            var result = and(depth)
            while (take("OR")) {
                val right = and(depth)
                result = when {
                    result in setOf(LicenseVerdict.MATCH,LicenseVerdict.ALLOWED_OPTION) ||
                        right in setOf(LicenseVerdict.MATCH,LicenseVerdict.ALLOWED_OPTION) -> LicenseVerdict.ALLOWED_OPTION
                    result == LicenseVerdict.UNKNOWN || right == LicenseVerdict.UNKNOWN -> LicenseVerdict.UNKNOWN
                    else -> LicenseVerdict.OUTSIDE_POLICY
                }
            }
            return result
        }
    }
    return runCatching { Parser().let { p -> p.or(0).also { require(p.index == tokens.size) } } }.getOrDefault(LicenseVerdict.UNKNOWN)
}

@Suppress("UNCHECKED_CAST")
private fun licenseObject(value: Any?): Map<String,Any?> = value as? Map<String,Any?> ?: error("Invalid license inventory object.")
private fun label(value: Any?): String = cleaned((value as? String).orEmpty()).take(180).replace(Regex("[\\p{Cntrl}]")," ")
private fun expressionLabel(value: String): String = cleaned(value).take(400).replace(Regex("[\\p{Cntrl}]")," ")

/** Reads declared licensing evidence only; never infers a license from a dependency name. */
internal fun licenseInventory(raw: String, allowed: Set<String>): LicenseCheck {
    val root = licenseObject(ContractJson(raw).parse())
    val findings = mutableListOf<LicenseFinding>()
    fun finding(component: String, expression: String, evidence: String, verdict: LicenseVerdict = classifyLicense(expression,allowed)) {
        require(findings.size < 2000) { "Inventory exceeds 2,000 reviewed components." }
        findings += LicenseFinding(component.ifBlank { "(unnamed component)" },expressionLabel(expression),verdict,evidence)
    }
    val format = when {
        root["bomFormat"] == "CycloneDX" -> {
            require((root["specVersion"] as? String) in setOf("1.4","1.5","1.6","1.7")) { "Unsupported CycloneDX version." }
            fun visit(rawComponents: Any?, depth: Int) {
                require(depth <= 32)
                val components = rawComponents as? List<*> ?: error("Expected component list.")
                components.forEach { value ->
                    val item = licenseObject(value)
                    val component = listOf(label(item["group"]),label(item["name"]),label(item["version"])).filter(String::isNotBlank).joinToString(" · ")
                    val licenses = item["licenses"] as? List<*>
                    if (licenses.isNullOrEmpty()) finding(component,"","No declared license",LicenseVerdict.UNKNOWN)
                    else {
                        val entries = licenses.map { licenseObject(it) }
                        if (entries.size == 1 && entries[0]["expression"] is String) {
                            finding(component,entries[0]["expression"] as String,"CycloneDX expression")
                        } else if (entries.all { it["license"] is Map<*,*> && "expression" !in it }) {
                            val ids = entries.map { licenseObject(it["license"])["id"] as? String }
                            if (ids.any { it.isNullOrBlank() }) finding(component,"","Named or custom license; inspect original metadata",LicenseVerdict.UNKNOWN)
                            else if (ids.size == 1) finding(component,requireNotNull(ids.first()),"CycloneDX license ID")
                            else {
                                val expressions = ids.map { requireNotNull(it) }
                                val outcomes = expressions.map { classifyLicense(it,allowed) }
                                val result = when {
                                    outcomes.any { it == LicenseVerdict.OUTSIDE_POLICY } -> LicenseVerdict.OUTSIDE_POLICY
                                    else -> LicenseVerdict.UNKNOWN
                                }
                                finding(component,expressions.joinToString(", "),"Multiple listed licenses; relationship needs review",result)
                            }
                        } else finding(component,"","Unsupported or mixed license choice",LicenseVerdict.UNKNOWN)
                    }
                    if ("components" in item) visit(item["components"],depth+1)
                }
            }
            visit(root["components"] ?: emptyList<Any?>(),0)
            "CycloneDX ${root["specVersion"]}"
        }
        (root["spdxVersion"] as? String) in setOf("SPDX-2.1","SPDX-2.2","SPDX-2.3") -> {
            val packages = root["packages"] as? List<*> ?: error("Expected SPDX packages.")
            packages.forEach { rawPackage ->
                val item = licenseObject(rawPackage)
                val component = listOf(label(item["name"]),label(item["versionInfo"])).filter(String::isNotBlank).joinToString(" · ")
                val concluded = item["licenseConcluded"] as? String
                val declared = item["licenseDeclared"] as? String
                val explicitConclusion = concluded?.takeIf { it.isNotBlank() && it != "NOASSERTION" }
                val expression = explicitConclusion ?: declared.orEmpty()
                val evidence = if (explicitConclusion == null) "Declared license; no conclusion"
                    else if (declared != null && declared != "NOASSERTION" && declared != concluded) "Declared and concluded differ; review original"
                    else "Concluded license"
                val verdict = if (explicitConclusion != null && declared != null && declared != "NOASSERTION" && declared != concluded)
                    LicenseVerdict.UNKNOWN else classifyLicense(expression,allowed)
                finding(component,expression,evidence,verdict)
            }
            "SPDX ${root["spdxVersion"]}"
        }
        else -> error("Choose a CycloneDX 1.4–1.7 or SPDX 2.x JSON inventory.")
    }
    return LicenseCheck(findings,format)
}
