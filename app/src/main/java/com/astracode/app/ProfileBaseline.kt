package com.astracode.app

import java.util.Locale

internal data class ProfileBaseline(val identity: String, val values: Map<String,String>, val recordedAt: Long) {
    fun record(): Map<String,String> = values.mapNotNull { (key,value) ->
        measuredQuantity(key,value)?.let { n ->
            val clean = when (key) {
                "CPU" -> "$n%"
                "Janky" -> "($n%)"
                "P90" -> "${n}ms"
                else -> n.toString()
            }
            "value:$key" to clean
        }
    }.toMap() + mapOf("target" to identity,"at" to recordedAt.toString())

    companion object {
        fun restore(saved: Map<String,String>, target: String): ProfileBaseline? {
            if (saved["target"] != target) return null
            val whenRecorded = saved["at"]?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            val values = saved.filterKeys { it.startsWith("value:") }.mapKeys { it.key.removePrefix("value:") }
                .filter { (name,value) -> measuredQuantity(name,value) != null }
            return ProfileBaseline(target,values,whenRecorded)
        }
    }
}

internal const val ProfileBaselineSlot = "device-performance-baseline"
internal fun profileTargetIdentity(serial: String, appId: String): String = contentId("$serial\n$appId".toByteArray())

private val measuredUnits = linkedMapOf(
    "PSS · KiB" to "KiB", "RSS · KiB" to "KiB", "CPU" to "pp", "P90" to "ms", "Start · ms" to "ms", "Janky" to "pp",
)

private fun measuredQuantity(name: String, source: String): Double? {
    if (name !in measuredUnits) return null
    val value = if (name == "Janky") Regex("""\(([\d.]+)%\)""").find(source)?.groupValues?.get(1)
        else source.removeSuffix("%").removeSuffix("ms").trim()
    return value?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..1_000_000_000.0 }
}

internal fun profileDeltas(baseline: Map<String,String>, current: Map<String,String>): Map<String,String> =
    measuredUnits.mapNotNull { (name,unit) ->
        val before = baseline[name]?.let { measuredQuantity(name,it) } ?: return@mapNotNull null
        val after = current[name]?.let { measuredQuantity(name,it) } ?: return@mapNotNull null
        val difference = after-before
        val display = if (difference == 0.0) "no change" else String.format(Locale.US,"%+.1f %s",difference,unit)
        name to display
    }.toMap()
