package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

internal enum class HealthCheckKind { Build, Tests, Lint }
internal data class HealthSample(
    val at: Long,
    val projectFingerprint: String,
    val checkFingerprint: String,
    val files: Int,
    val dependencies: Int,
    val mixedVersions: Int,
    val results: Map<HealthCheckKind,Boolean>,
    val stableSource: Boolean = false,
) {
    init {
        require(at > 0 && projectFingerprint.isNotBlank() && checkFingerprint.isNotBlank())
        require(files >= 0 && dependencies >= 0 && mixedVersions >= 0)
        require(results.keys.containsAll(listOf(HealthCheckKind.Build, HealthCheckKind.Tests)))
    }
}

internal fun newerHealth(history: List<HealthSample>, sample: HealthSample): List<HealthSample> =
    (listOf(sample) + history).sortedByDescending { it.at }.take(12)

internal fun healthChanges(history: List<HealthSample>): Pair<List<HealthCheckKind>,List<HealthCheckKind>>? {
    val current = history.firstOrNull() ?: return null
    val prior = history.drop(1).firstOrNull { it.checkFingerprint == current.checkFingerprint } ?: return null
    val common = current.results.keys.intersect(prior.results.keys)
    return (
        common.filter { current.results[it] == false && prior.results[it] == true } to
            common.filter { current.results[it] == true && prior.results[it] == false }
    )
}

internal fun encodeHealth(samples: List<HealthSample>): String = JSONArray(samples.take(12).map { item ->
    JSONObject().put("at",item.at).put("source",item.projectFingerprint).put("check",item.checkFingerprint)
        .put("files",item.files).put("dependencies",item.dependencies).put("mixed",item.mixedVersions)
        .put("results",JSONObject(item.results.mapKeys { it.key.name })).put("stableSource",item.stableSource)
}).toString()

internal fun readHealth(raw: String?): List<HealthSample> = runCatching {
    val values = JSONArray(raw ?: "[]")
    (0 until minOf(values.length(),12)).mapNotNull { i ->
        runCatching {
            val v = values.getJSONObject(i)
            val r = v.getJSONObject("results")
            val results = HealthCheckKind.entries.filter { r.has(it.name) }.associateWith {
                r.get(it.name) as? Boolean ?: error("Unknown check state")
            }
            HealthSample(v.getLong("at"),v.getString("source"),v.getString("check"),v.getInt("files"),
                v.getInt("dependencies"),v.getInt("mixed"),results,v.optBoolean("stableSource",false))
        }.getOrNull()
    }.sortedByDescending { it.at }
}.getOrDefault(emptyList())
