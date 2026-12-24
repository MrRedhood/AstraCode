package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*
import okhttp3.Request
import java.nio.charset.CodingErrorAction

/** Match the explicitly chosen documented path to the concrete reviewed URL. */
internal fun matchesApiContractPath(template: String, actual: String): Boolean {
    val concrete = actual.substringBefore('?')
    if (concrete.contains(Regex("(?i)%2f|%5c|%2e")) || concrete.split('/').any { it == "." || it == ".." }) return false
    val parts = template.split('/')
    val observed = concrete.split('/')
    return parts.size == observed.size && parts.zip(observed).all { (expected, value) ->
        if (expected.matches(Regex("\\{[A-Za-z0-9_.-]+\\}"))) value.isNotBlank() && value.none { it in "{}" }
        else expected == value
    }
}

private suspend fun contractGet(url: String): Pair<Int, String> = runInterruptible(Dispatchers.IO) {
    val request = Request.Builder().url(url).get().header("Accept", "application/json").build()
    webClient.newBuilder().followRedirects(false).followSslRedirects(false).build().newCall(request).execute().use { response ->
        val media = response.body?.contentType()
        require(media?.type == "application" && media.subtype == "json") { "Server did not return application/json." }
        val bytes = response.peekBody(524289).bytes()
        require(bytes.size <= 524288) { "Response exceeds 512 KiB; no truncated verification." }
        val body = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        response.code to body
    }
}

private suspend fun DevelopmentRun.saveContractEvidence(spec: String, evidence: ContractEvidence, source: String,
                                                        method: String, template: String, status: Int, expected: Int, fixtureDigest: String? = null): String {
    val summary = buildString {
        appendLine(if (evidence.passed) "PASS · supported body contract" else "FAIL · body contract")
        appendLine("$source · $method ${cleaned(template).take(500)} · expected HTTP $expected · observed $status")
        appendLine("Schema SHA-256 · " + contentId(spec.toByteArray()))
        fixtureDigest?.let { appendLine("Fixture set SHA-256 · $it") }
        evidence.errors.forEach { appendLine(cleaned(it).take(500)) }
    }.take(16000)
    withContext(Dispatchers.IO) {
        records.save("api-contract-evidence", mapOf("at" to System.currentTimeMillis().toString(), "result" to summary))
    }
    return summary
}

@Composable
internal fun Bench.contractControls() {
    var opened by remember { mutableStateOf(false) }
    OutlinedButton({ opened = !opened }, Modifier.fillMaxWidth()) { Text("API contract tests") }
    if (!opened) return
    Note("Verify saved JSON request and response fixtures offline, or one reviewed public HTTPS GET against documented OpenAPI 3.0 JSON bodies. Supports explicit types, local non-recursive component references, required fields, additional properties, arrays, enums and size/numeric limits. Unsupported keywords, other schema dialects, formats and recursive references stop rather than report a false pass. This verifies JSON bodies and response status, not header, query parameter or endpoint security constraints.")
    input("contractSpec","OpenAPI 3.0 JSON path",1000)
    input("contractTemplate","Exact documented path template",1000)
    choices(listOf("GET","POST","PUT","PATCH","DELETE"),get("contractMethod").ifBlank { "GET" }) { set("contractMethod",it) }
    input("contractExpected","Documented HTTP status (e.g. 200)",3)
    input("contractFixture","Saved JSON response fixture path",1000)
    input("contractRequest","Optional JSON request fixture path",1000)
    input("contractObserved","Fixture's observed HTTP status",3)
    val method = get("contractMethod").ifBlank { "GET" }
    val expected = get("contractExpected").toIntOrNull()
    val observed = get("contractObserved").toIntOrNull()
    val ready = expected != null && expected in 100..599 && get("contractSpec").isNotBlank() && get("contractTemplate").isNotBlank()
    task("Test saved response fixture", ready && observed != null && observed in 100..599 && get("contractFixture").isNotBlank()) {
        val specPath = get("contractSpec"); val fixturePath = get("contractFixture"); val template = get("contractTemplate")
        val requestPath = get("contractRequest")
        val (spec, fixture, request) = withContext(Dispatchers.IO) {
            Triple(requireNotNull(projectText(storage,specPath)), requireNotNull(projectText(storage,fixturePath)),
                if (requestPath.isBlank()) null else requireNotNull(projectText(storage,requestPath)))
        }
        val result = withContext(Dispatchers.Default) {
            ApiResponseContract(spec,method,template,requireNotNull(expected)).verify(requireNotNull(observed),fixture,request)
        }
        saveContractEvidence(spec,result,"Saved fixture (user-supplied status)",method,template,requireNotNull(observed),requireNotNull(expected),contentId((contentId(fixture.toByteArray()) + (request?.let { contentId(it.toByteArray()) }.orEmpty())).toByteArray()))
    }
    task("Review and test live GET",ready && method == "GET" && get("origin").isNotBlank() && get("apiPath").isNotBlank()) {
        val template = get("contractTemplate"); val path = get("apiPath")
        require(matchesApiContractPath(template,path)) { "Fill the API explorer path to match this documented template." }
        val spec = withContext(Dispatchers.IO) { requireNotNull(projectText(storage,get("contractSpec"))) }
        val contract = withContext(Dispatchers.Default) { ApiResponseContract(spec,"GET",template,requireNotNull(expected)) }
        require(contract.verifyRequest(null).passed) { "Documented GET requires a body; use saved fixtures." }
        val url = apiEndpoint(get("origin"),path)
        require(cleaned(url) == url) { "Remove credentials from URL before testing." }
        check(gate.review("Test live API response?","GET $url\nThe selected public service receives this request. No response body is saved or sent to an AI provider.","Send GET"))
        val (status, body) = contractGet(url)
        val result = withContext(Dispatchers.Default) { contract.verify(status,body) }
        saveContractEvidence(spec,result,"Live public HTTPS GET","GET",template,status,requireNotNull(expected))
    }
    task("Save fixture test settings", ready && observed != null && observed in 100..599 && get("contractFixture").isNotBlank()) {
        val keys = listOf("contractSpec","contractTemplate","contractMethod","contractExpected","contractFixture","contractRequest","contractObserved")
        val values = keys.associateWith { get(it) }
        require(values.values.all { cleaned(it) == it }) { "Remove credentials before saving test settings." }
        withContext(Dispatchers.IO) { records.save("api-contract-case",values) }
        "Saved one workspace fixture case. Paths are references; response and specification are read afresh each run."
    }
    task("Load saved fixture test") {
        val saved = withContext(Dispatchers.IO) { records.read("api-contract-case") }
        require(saved.isNotEmpty()) { "No saved fixture case." }
        listOf("contractSpec","contractTemplate","contractMethod","contractExpected","contractFixture","contractRequest","contractObserved").forEach { set(it,saved[it].orEmpty()) }
        "Loaded fixture case. Nothing has been executed."
    }
    task("Clear saved contract case and evidence") {
        withContext(Dispatchers.IO) {
            records.save("api-contract-case",emptyMap())
            records.save("api-contract-evidence",emptyMap())
        }
        "Cleared saved contract settings and evidence. Project files were unchanged."
    }
    task("Show last contract evidence") {
        val saved = withContext(Dispatchers.IO) { records.read("api-contract-evidence") }
        val timestamp = saved["at"]?.toLongOrNull() ?: error("No verified contract result.")
        java.text.DateFormat.getDateTimeInstance().format(java.util.Date(timestamp)) + "\n" + saved["result"].orEmpty() +
            "\nHistorical result only; rerun after files or server change."
    }
}
