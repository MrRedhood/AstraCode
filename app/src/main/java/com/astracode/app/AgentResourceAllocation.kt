package com.astracode.app

internal data class AgentResourceObservation(val processors:Int,val availableMemoryMiB:Long,val lowMemory:Boolean,val batterySaver:Boolean,val batteryPercent:Int?,val charging:Boolean,val thermal:Int?=null){
    init{require(processors>=1 && availableMemoryMiB>=0 && (batteryPercent==null || batteryPercent in 0..100))}
}
internal data class AgentResourceAllocation(val concurrent:Int,val reason:String)
internal fun adaptiveAgentAllocation(requested:Int,observation:AgentResourceObservation):AgentResourceAllocation{
    require(requested in 1..4)
    val limit=when{
        observation.lowMemory->1
        observation.thermal?.let{it>=2}==true->1
        observation.batterySaver || !observation.charging && observation.batteryPercent?.let{it<25}==true->1
        observation.availableMemoryMiB<384->1
        observation.availableMemoryMiB<768->2
        else->minOf(4,observation.processors.coerceAtLeast(1))
    }
    val reason=when{
        observation.lowMemory->"system low-memory"
        observation.thermal?.let{it>=2}==true->"thermal pressure"
        observation.batterySaver->"battery saver"
        !observation.charging && observation.batteryPercent?.let{it<25}==true->"low battery"
        observation.availableMemoryMiB<384->"limited available memory"
        observation.availableMemoryMiB<768->"moderate available memory"
        else->"available CPU/memory"
    }
    return AgentResourceAllocation(minOf(requested,limit),reason)
}
internal fun observeAgentResources(context:android.content.Context):AgentResourceObservation{
    val memory=android.app.ActivityManager.MemoryInfo()
    requireNotNull(context.getSystemService(android.app.ActivityManager::class.java)).getMemoryInfo(memory)
    val battery=requireNotNull(context.getSystemService(android.os.BatteryManager::class.java))
    val power=requireNotNull(context.getSystemService(android.os.PowerManager::class.java))
    val percent=battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf{it in 0..100}
    return AgentResourceObservation(Runtime.getRuntime().availableProcessors().coerceAtLeast(1),memory.availMem/1048576,memory.lowMemory,power.isPowerSaveMode,percent,battery.isCharging,
        if(android.os.Build.VERSION.SDK_INT>=29)power.currentThermalStatus else null)
}
