package com.astracode.app

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal data class PocketResourceSample(
    val cores:Int,val availableMiB:Long,val totalMiB:Long,val lowMemory:Boolean,
    val battery:Int?,val charging:Boolean,val saver:Boolean,val thermal:Int?,
    val storageFreeMiB:Long,val storageTotalMiB:Long,val appPssKiB:Int,
    val appCpuMillis:Long,val elapsedMillis:Long
)
internal fun pocketResourceSample(context:Context):PocketResourceSample{
    val mem=ActivityManager.MemoryInfo()
    requireNotNull(context.getSystemService(ActivityManager::class.java)).getMemoryInfo(mem)
    val battery=requireNotNull(context.getSystemService(BatteryManager::class.java))
    val power=requireNotNull(context.getSystemService(PowerManager::class.java))
    val pss=Debug.MemoryInfo().also{Debug.getMemoryInfo(it)}
    return PocketResourceSample(Runtime.getRuntime().availableProcessors().coerceAtLeast(1),mem.availMem/1048576,
        mem.totalMem/1048576,mem.lowMemory,battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf{it in 0..100},
        battery.isCharging,power.isPowerSaveMode,
        if(Build.VERSION.SDK_INT>=29)power.currentThermalStatus else null,
        context.filesDir.usableSpace/1048576,context.filesDir.totalSpace/1048576,pss.totalPss,
        Process.getElapsedCpuTime(),SystemClock.elapsedRealtime())
}
internal data class PocketBuildAllocation(val workers:Int,val heapMiB:Int,val blocked:String?,val reason:String)
internal fun pocketBuildAllocation(sample:PocketResourceSample,lowMode:Boolean):PocketBuildAllocation{
    val blocked=when{
        sample.lowMemory || sample.availableMiB<320 -> "Insufficient available memory"
        sample.thermal!=null && sample.thermal>=4 -> "Critical thermal pressure; allow the phone to cool"
        !sample.charging && sample.battery?.let{it<15}==true -> "Connect power before building"
        sample.storageFreeMiB<256 -> "Insufficient free app storage"
        else -> null
    }
    val limit=when{
        lowMode||sample.saver||!sample.charging&&sample.battery?.let{it<30}==true||sample.thermal?.let{it>=2}==true||sample.availableMiB<768 -> 1
        sample.availableMiB<1536 -> 2
        else -> 4
    }
    val heap=(sample.availableMiB/3).coerceIn(256,if(lowMode)512L else 1536L).toInt()
    val reason=when{
        lowMode -> "Low-memory development profile"
        sample.thermal?.let{it>=2}==true -> "Thermal pressure"
        sample.saver -> "Battery Saver"
        !sample.charging&&sample.battery?.let{it<30}==true -> "Low battery"
        else -> "Measured free RAM and CPU availability"
    }
    return PocketBuildAllocation(minOf(limit,sample.cores.coerceAtLeast(1)),heap,blocked,reason)
}
internal fun pocketAppCpuPercent(previous:PocketResourceSample,current:PocketResourceSample):Double?{
    val time=current.elapsedMillis-previous.elapsedMillis
    val cpu=current.appCpuMillis-previous.appCpuMillis
    if(time<=0L||cpu<0L)return null
    return (100.0*cpu/time/current.cores.coerceAtLeast(1)).coerceIn(0.0,100.0)
}

internal data class PocketStorageGroup(val bytes:Long,val files:Int)
internal data class PocketStorageReport(val groups:Map<String,PocketStorageGroup>,val oldGeneratedBytes:Long,val skipped:Int,val complete:Boolean)
internal fun pocketStorageCategory(path:String):String{
    val parts=path.split('/')
    return when{
        ".git" in parts -> "Version control"
        parts.any{it in setOf("node_modules",".venv","venv",".gradle",".dart_tool","vendor")} -> "Dependencies and caches"
        parts.any{it in setOf("build","dist",".cxx","target","__pycache__",".next")} -> "Generated output"
        parts.any{it in setOf("assets","res","resources","images","media")} -> "Assets and resources"
        path.substringAfterLast('.',"").lowercase() in setOf("kt","kts","java","js","jsx","ts","tsx","py","c","cpp","h","hpp","rs","go","dart","css","html","xml","sql","sh","swift","rb","php","cs") -> "Source and configuration"
        else -> "Other project data"
    }
}
internal fun inspectPocketStorage(root:File,now:Long=System.currentTimeMillis(),maxEntries:Int=50_000):PocketStorageReport{
    require(root.isDirectory && root.absoluteFile==root.canonicalFile && maxEntries in 1..50_000)
    val base=root.toPath()
    val groups=linkedMapOf<String,PocketStorageGroup>();var visited=0;var old=0L;var skipped=0;var complete=true
    fun next():Boolean{if(Thread.currentThread().isInterrupted)throw InterruptedException();visited++;if(visited>maxEntries){complete=false;return false};return true}
    Files.walkFileTree(base,object:SimpleFileVisitor<Path>(){
        override fun preVisitDirectory(dir:Path,attrs:BasicFileAttributes):FileVisitResult{
            if(!next())return FileVisitResult.TERMINATE
            if(base.relativize(dir).nameCount>80){skipped++;complete=false;return FileVisitResult.SKIP_SUBTREE}
            return FileVisitResult.CONTINUE
        }
        override fun visitFile(file:Path,attrs:BasicFileAttributes):FileVisitResult{
            if(!next())return FileVisitResult.TERMINATE
            if(!attrs.isRegularFile||attrs.isSymbolicLink){skipped++;return FileVisitResult.CONTINUE}
            val category=pocketStorageCategory(base.relativize(file).toString().replace(File.separatorChar,'/'))
            val prior=groups[category]?:PocketStorageGroup(0,0)
            groups[category]=PocketStorageGroup(Math.addExact(prior.bytes,attrs.size()),prior.files+1)
            if(category=="Generated output" && attrs.lastModifiedTime().toMillis() in 1..(now-30L*86400000L))old=Math.addExact(old,attrs.size())
            return FileVisitResult.CONTINUE
        }
        override fun visitFileFailed(file:Path,error:java.io.IOException):FileVisitResult{
            skipped++;complete=false;return if(next())FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
        }
    })
    return PocketStorageReport(groups,old,skipped,complete)
}


internal fun pocketLowMemoryPreference(workspace:String)="pocket-low-memory:$workspace"
internal fun pocketLowMemoryEnabled(prefs:android.content.SharedPreferences,workspace:String)=prefs.getBoolean(pocketLowMemoryPreference(workspace),false)
internal fun pocketEffectiveUiOptions(options:AstraWorkspaceOptions,low:Boolean):AstraWorkspaceOptions=
    if(low)options.copy(compactMinimap=false,miniEditorMascot=false,terminalScrollback=1000,
        parallelComparisonLimit=1,idleGestures=false) else options
internal fun pocketNewEditorLimit(normal:Long,low:Boolean):Long=if(low)normal/2L else normal
