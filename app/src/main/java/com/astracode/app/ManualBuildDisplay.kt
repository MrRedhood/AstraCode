package com.astracode.app

import com.astracode.buildengine.BuildExecutionResult
import java.util.Locale

/** UI receipt for one actual manual Gradle request, not a guessed progress meter. */
internal enum class ManualBuildStage(val label:String,val active:Boolean=false,val cancellable:Boolean=false){
    BLOCKED("Blocked before launch"),
    PREPARING("Preparing build",true,true),
    EXECUTING("Executing",true,true),
    INSPECTING("Inspecting build output",true,true),
    STOPPING("Stop requested · waiting for cleanup",true),
    FINALIZING("Saving build receipt",true),
    SUCCEEDED("Build exited successfully"),
    FAILED("Build failed"),
    TIMED_OUT("Build timed out"),
    CANCELLED("Build cancelled"),
    INTERRUPTED("Build interrupted"),
}

internal enum class ManualBuildRecovery(val label:String){
    TOOLCHAINS("Open Toolchains"), OFFLINE_BUILDS("Open offline builds")
}

internal enum class ManualBuildSourceEvidence(val label:String){
    MATCHED("Eligible saved sources matched during this run. Later edits are not included."),
    CHANGED("Eligible saved sources changed during the run; build output does not verify the current source."),
    UNAVAILABLE("Saved-source comparison unavailable. The exit receipt is not current-source proof.")
}

internal data class ManualBuildDisplay(
    val stage:ManualBuildStage,
    val beganAt:Long?=null,
    val finalElapsed:Long?=null,
    val exitCode:Int?=null,
    val source:ManualBuildSourceEvidence?=null,
    val recovery:ManualBuildRecovery?=null,
){
    init{
        require(beganAt==null||beganAt>=0)
        require(finalElapsed==null||finalElapsed>=0)
        require(!stage.active||beganAt!=null&&finalElapsed==null)
        require(stage!=ManualBuildStage.SUCCEEDED||exitCode==0)
        require(recovery==null||stage==ManualBuildStage.BLOCKED)
    }
    fun elapsedAt(now:Long):Long?=finalElapsed?:beganAt?.let{(now-it).coerceAtLeast(0)}
    fun started()=if(stage==ManualBuildStage.PREPARING)copy(stage=ManualBuildStage.EXECUTING)else this
    fun inspecting()=if(stage in setOf(ManualBuildStage.PREPARING,ManualBuildStage.EXECUTING))
        copy(stage=ManualBuildStage.INSPECTING)else this
    fun stopping()=if(stage.cancellable)copy(stage=ManualBuildStage.STOPPING)else this
    fun finalizing()=if(stage.active)copy(stage=ManualBuildStage.FINALIZING)else this
    fun finish(next:ManualBuildStage,now:Long,exit:Int?,before:String?,after:String?,recovery:ManualBuildRecovery?=null):ManualBuildDisplay{
        require(!next.active)
        val evidence=if(next==ManualBuildStage.SUCCEEDED)when{
            before==null||after==null->ManualBuildSourceEvidence.UNAVAILABLE
            before==after->ManualBuildSourceEvidence.MATCHED
            else->ManualBuildSourceEvidence.CHANGED
        }else null
        return copy(stage=next,finalElapsed=elapsedAt(now),exitCode=exit,source=evidence,recovery=recovery)
    }
    companion object{
        fun begin(now:Long)=ManualBuildDisplay(ManualBuildStage.PREPARING,beganAt=now)
    }
}

internal fun manualBuildResultStage(result:BuildExecutionResult):ManualBuildStage=when{
    result.cancelled->ManualBuildStage.CANCELLED
    result.timedOut->ManualBuildStage.TIMED_OUT
    result.succeeded->ManualBuildStage.SUCCEEDED
    else->ManualBuildStage.FAILED
}

internal fun manualBuildElapsedLabel(millis:Long):String{
    val seconds=millis.coerceAtLeast(0)/1000
    val hours=seconds/3600
    return if(hours>0)String.format(Locale.ROOT,"%d:%02d:%02d",hours,(seconds/60)%60,seconds%60)
    else String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60)
}
