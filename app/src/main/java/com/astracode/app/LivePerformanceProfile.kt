package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

internal data class LiveProfileSample(val elapsedMs:Long,val pid:Int,val values:Map<String,Double>){
    init{require(elapsedMs>=0 && pid>0 && values.isNotEmpty() && values.keys.all{it in profileLiveKeys} && values.values.all{it.isFinite() && it>=0})}
}
private val profileLiveKeys=setOf("CPU","PSS KiB","RSS KiB","Frames","Janky frames","P90 ms","P99 ms")
internal fun liveProfileCommand(serial:String,pkg:String):String{
    val adb=adbPrefix(serial);val id=checkedPackage(pkg)
    return """
set -e
pid=$($adb shell pidof -s $id | tr -d '\r')
[[ "DOLLARpid" =~ ^[0-9]+$ ]] || exit 1
printf 'ASTRA_PROFILE_PID:%s\n' "DOLLARpid"
$adb shell dumpsys meminfo $id | grep -E 'TOTAL PSS:|TOTAL +[0-9]|TOTAL RSS:' || true
$adb shell dumpsys gfxinfo $id | grep -E 'Total frames rendered|Janky frames:|90th percentile|99th percentile' | head -8 || true
$adb shell dumpsys cpuinfo | grep -F "DOLLARpid/$id:" | head -1 || true
test "$($adb shell pidof -s $id | tr -d '\r')" = "DOLLARpid"
""".trimIndent().replace("DOLLAR","$")
}
internal fun parseLiveProfile(raw:String,elapsed:Long):LiveProfileSample{
    val pid=raw.lines().filter{it.startsWith("ASTRA_PROFILE_PID:")}.singleOrNull()?.substringAfter(':')?.toIntOrNull()?.takeIf{it>0}?:error("No stable process identity.")
    val patterns=mapOf("CPU" to """([\d.]+)%\s+\d+/""","PSS KiB" to """TOTAL(?: PSS:)?\s+(\d+)""","RSS KiB" to """TOTAL RSS:\s*(\d+)""",
        "Frames" to """Total frames rendered:\s*(\d+)""","Janky frames" to """Janky frames:\s*(\d+)""","P90 ms" to """90th percentile:\s*(\d+)ms""","P99 ms" to """99th percentile:\s*(\d+)ms""")
    val values=patterns.mapNotNull{(name,regex)->Regex(regex).find(raw)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf{it.isFinite() && it>=0}?.let{name to it}}.toMap()
    return LiveProfileSample(elapsed,pid,values)
}
internal data class LiveProfileTrace(val target:String,val at:Long,val samples:List<LiveProfileSample>){
    init{
        require(target.isNotBlank() && target.length<=240 && at>0 && samples.size in 2..12)
        require(samples.map{it.pid}.distinct().size==1 && samples.zipWithNext().all{(a,b)->b.elapsedMs>a.elapsedMs})
    }
    fun counterDelta(key:String):Double?{
        require(key in setOf("Frames","Janky frames"))
        val values=samples.map{it.values[key] ?:return null}
        if(values.zipWithNext().any{(a,b)->b<a})return null
        return values.last()-values.first()
    }
    fun encode():String=JSONObject().put("target",target).put("at",at).put("samples",JSONArray(samples.map{s->
        JSONObject().put("elapsed",s.elapsedMs).put("pid",s.pid).put("values",JSONObject(s.values))
    })).toString()
    companion object{
        fun decode(raw:String):LiveProfileTrace{
            val o=JSONObject(raw);val a=o.getJSONArray("samples");require(a.length() in 2..12)
            val samples=List(a.length()){i->
                val item=a.getJSONObject(i);val values=item.getJSONObject("values")
                LiveProfileSample(item.getLong("elapsed"),item.getInt("pid"),values.keys().asSequence().associateWith{values.getDouble(it)})
            }
            return LiveProfileTrace(o.getString("target"),o.getLong("at"),samples)
        }
    }
}
