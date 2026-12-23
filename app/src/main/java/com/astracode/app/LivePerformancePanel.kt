package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.livePerformancePanel(serial:String,pkg:String,ready:Boolean){
    val target=if(ready)profileTargetIdentity(serial,pkg) else ""
    var live by remember(target){mutableStateOf<List<LiveProfileSample>>(emptyList())}
    var trace by remember(target){mutableStateOf<LiveProfileTrace?>(null)}
    var count by remember{mutableIntStateOf(5)}
    var note by remember(target){mutableStateOf("")}
    SectionHeading("Live performance profiler")
    Note("Sample actual authorized Android app process over time without restarting or clearing metrics. CPU, PSS/RSS memory, frame counters and render percentiles are shown only when the device reports them. Process restart or missing metrics stops collection; prior samples remain observed, not a verified complete trace. Existing launch sample measures startup separately. No raw log or screen content retained.")
    choices(listOf("5 samples","10 samples"),count.toString()+" samples"){count=it.substringBefore(' ').toInt()}
    task("Review and collect live samples",ready){
        val exactSerial=serial;val exactPkg=pkg;val exactCount=count
        check(gate.review("Read performance over time?",exactPkg+" on "+exactSerial+"\n"+exactCount+" read-only samples spaced at least two seconds apart. No restart or input. Device dumpsys may add sampling overhead; no provider sharing.","Collect samples"))
        live=emptyList();trace=null;note="Collecting 0/"+exactCount
        val started=System.nanoTime()
        try{
            repeat(exactCount){i->
                if(i>0)delay(2000)
                val result=command(liveProfileCommand(exactSerial,exactPkg),privateOutput=true)
                check(result.ok){"Process missing or changed during sample."}
                val sample=parseLiveProfile(result.text,(System.nanoTime()-started)/1_000_000L)
                require(live.isEmpty() || sample.pid==live.first().pid){"App process restarted; no continuous trace asserted."}
                live=live+sample
                note="Collecting "+live.size+"/"+exactCount
            }
            val complete=LiveProfileTrace(profileTargetIdentity(exactSerial,exactPkg),System.currentTimeMillis(),live)
            withContext(Dispatchers.IO){records.save("live-profile-trace",mapOf("trace" to complete.encode()))}
            trace=complete;note="Complete measured process trace"
            "Saved "+complete.samples.size+" actual process samples locally."
        }finally{if(trace==null)note="Incomplete trace · "+live.size+" observed samples"}
    }
    task("Load latest trace for this device/app",ready){
        val saved=withContext(Dispatchers.IO){records.read("live-profile-trace")["trace"]?.let{LiveProfileTrace.decode(it)}}
        trace=saved?.takeIf{it.target==target}
        live=trace?.samples.orEmpty()
        note=if(trace==null)"No matching saved trace" else "Historical measured trace"
        note
    }
    if(live.isNotEmpty()){
        Note(note)
        val maxPss=live.mapNotNull{it.values["PSS KiB"]}.maxOrNull()?.coerceAtLeast(1.0) ?:1.0
        live.forEach{sample->
            Text((sample.elapsedMs/1000.0).toString()+" s · PID "+sample.pid,style=MaterialTheme.typography.labelMedium)
            Note(sample.values.entries.joinToString(" · "){it.key+" "+it.value})
            sample.values["CPU"]?.let{v->LinearProgressIndicator(progress={(v/100).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())}
            sample.values["PSS KiB"]?.let{v->LinearProgressIndicator(progress={(v/maxPss).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())}
        }
        Note("CPU bars capped at 100% (values may be higher); PSS bars scaled to observed maximum. Frames and jank are cumulative device counters.")
        trace?.let{value->
            Note("Measured frame counter change "+(value.counterDelta("Frames")?.toString() ?: "unavailable or reset")+
                " · janky counter change "+(value.counterDelta("Janky frames")?.toString() ?: "unavailable or reset"))
        }
    }
}
