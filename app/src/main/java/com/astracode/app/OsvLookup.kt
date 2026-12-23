package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

internal data class OsvRequest(val coordinate: AdvisoryCoordinate,val pageToken: String?=null)
internal data class OsvLookup(val items: Map<AdvisoryCoordinate,Map<String,String>>,val incomplete: Set<AdvisoryCoordinate>)

/** Official OSV querybatch response ordering and per-query pagination; cap retries/pages and report incomplete. */
internal fun lookupOsv(selected: List<AdvisoryCoordinate>, query:(List<OsvRequest>)->JSONObject): OsvLookup {
    require(selected.size in 1..100 && selected.distinct().size==selected.size)
    selected.forEach(AdvisoryCoordinate::validate)
    val entries=selected.associateWith { sortedMapOf<String,String>() }
    val incomplete=linkedSetOf<AdvisoryCoordinate>()
    val seen=selected.associateWith { hashSetOf<String>() }
    var pending=selected.map { OsvRequest(it) }
    repeat(3) { round ->
        if(pending.isEmpty()) return@repeat
        val rows=query(pending).getJSONArray("results")
        check(rows.length()==pending.size) { "OSV response count mismatch." }
        val next=mutableListOf<OsvRequest>()
        pending.forEachIndexed { index,request ->
            val row=rows.getJSONObject(index)
            val values=if(row.has("vulns")) row.getJSONArray("vulns") else JSONArray()
            require(values.length()<=4000) { "OSV advisory page exceeds review limit." }
            for(i in 0 until values.length()) {
                val item=values.getJSONObject(i)
                val id=item.getString("id")
                require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{1,99}"))) { "Invalid advisory ID returned." }
                val modified=item.optString("modified")
                require(modified.isEmpty() || runCatching { java.time.Instant.parse(modified) }.isSuccess) { "Invalid advisory modification date." }
                entries.getValue(request.coordinate)[id]=modified
            }
            if(row.has("next_page_token")) {
                val token=row.getString("next_page_token")
                require(token.isNotBlank() && token.length<=4096 && token.none { it.isISOControl() }) { "Invalid OSV page token." }
                if(round==2 || !seen.getValue(request.coordinate).add(token)) incomplete += request.coordinate
                else next+=OsvRequest(request.coordinate,token)
            }
        }
        pending=next
    }
    return OsvLookup(entries,incomplete)
}

internal fun lookupOsvBatches(selected:List<AdvisoryCoordinate>,query:(List<OsvRequest>)->JSONObject):OsvLookup{
    require(selected.size in 1..250 && selected.distinct().size==selected.size)
    val allItems=linkedMapOf<AdvisoryCoordinate,Map<String,String>>()
    val allIncomplete=linkedSetOf<AdvisoryCoordinate>()
    for(batch in selected.chunked(100)){
        val result=lookupOsv(batch,query);allItems.putAll(result.items);allIncomplete+=result.incomplete
    }
    return OsvLookup(allItems,allIncomplete)
}
internal fun advisoryReport(uses: List<LibraryUse>,resolved:Boolean=false): String {
    val all=fixedAdvisoryCoordinates(uses)
    require(all.isNotEmpty()) { "No eligible fixed Maven versions found." }
    if(resolved)require(all.size<=250){"Resolved advisory scope exceeds 250 approved coordinates."}
    val selected=all.take(if(resolved)250 else 100)
    val client=OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
        .addInterceptor(AstraOfflineHttpInterceptor)
        .callTimeout(30,TimeUnit.SECONDS).build()
    val result=lookupOsvBatches(selected) { page ->
        val queries=JSONArray()
        page.forEach { item ->
            val coordinate=item.coordinate
            queries.put(JSONObject().put("package",JSONObject().put("ecosystem","Maven").put("name",coordinate.artifact))
                .put("version",coordinate.version).apply { item.pageToken?.let { put("page_token",it) } })
        }
        val body=JSONObject().put("queries",queries).toString().toRequestBody("application/json".toMediaType())
        val request=Request.Builder().url("https://api.osv.dev/v1/querybatch").post(body).build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "OSV error "+response.code }
            val source=requireNotNull(response.body).source()
            check(!source.request(2_097_153)) { "OSV response too large." }
            JSONObject(source.readUtf8())
        }
    }
    val fingerprints=selected.joinToString("\n") { coordinate ->
        coordinate.artifact+"|"+coordinate.version+"|"+(coordinate in result.incomplete)+"|"+
            result.items.getValue(coordinate).entries.joinToString(",") { it.key+"@"+it.value }
    }
    return buildString {
        appendLine(if(resolved)"OSV · ${selected.size} approved fixed Maven versions from one previously observed resolved Gradle configuration; source-pinned, not a new resolution." else "OSV · ${selected.size} of ${all.size} fixed direct Maven versions checked. Dynamic, catalog and transitive versions excluded.")
        appendLine("Returned advisory evidence SHA-256 · "+contentId(fingerprints.toByteArray()))
        val count=result.items.values.sumOf { it.size }
        appendLine("Returned advisory records · $count")
        if(result.incomplete.isNotEmpty()) appendLine("Incomplete pagination for ${result.incomplete.size} coordinates; not a clean scan.")
        var displayed=0
        result.items.forEach { (coordinate,items) ->
            if(items.isEmpty()) return@forEach
            if(displayed<120) {
                appendLine(coordinate.artifact+":"+coordinate.version+" · ${items.size} records")
                items.forEach { (id,modified) ->
                    if(displayed<120) { appendLine("  $id"+modified.takeIf { it.isNotBlank() }?.let {" · modified $it"}.orEmpty()); displayed++ }
                }
            }
        }
        if(count>displayed) appendLine("Showing first $displayed returned records; fingerprint includes all bounded returned records.")
        if(count==0 && result.incomplete.isEmpty()) appendLine("No advisories returned for these selected versions; coverage is limited to these exact queried coordinates.")
    }.take(24000)
}
