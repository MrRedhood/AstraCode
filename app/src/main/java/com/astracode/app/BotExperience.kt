package com.astracode.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.view.SoundEffectConstants
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal enum class BotPersonality(val label: String, val idleIntervalMs: Long, val animationPeriod: Int) {
    Professional("Professional", 16000, 4200), Playful("Playful", 8000, 2800),
    Calm("Calm", 22000, 4800), Energetic("Energetic", 6000, 2400),
    Minimal("Minimal", 30000, 5000);
    companion object {
        fun read(raw: String?) = entries.firstOrNull { it.name == raw } ?: Playful
    }
}

internal data class BotExperiencePrefs(
    val visible:Boolean=true, val animate:Boolean=true, val sleep:Boolean=true,
    val randomIdle:Boolean=true, val followTheme:Boolean=false, val sound:Boolean=false,
    val haptic:Boolean=false, val adaptive:Boolean=true, val touchTracking:Boolean=true,
    val personality:BotPersonality=BotPersonality.Playful,
    val showNotices:Boolean=true, val swipeGestures:Boolean=true
)

internal class BotExperienceStore(private val prefs:SharedPreferences) {
    fun read()=BotExperiencePrefs(
        visible=prefs.getBoolean("visible",true), animate=prefs.getBoolean("animate",true),
        sleep=prefs.getBoolean("sleep",true), randomIdle=prefs.getBoolean("random",true),
        followTheme=prefs.getBoolean("theme",false), sound=prefs.getBoolean("sound",false),
        haptic=prefs.getBoolean("haptic",false), adaptive=prefs.getBoolean("adaptive",true),
        touchTracking=prefs.getBoolean("track",true),
        personality=BotPersonality.read(prefs.getString("personality",null)),
        showNotices=prefs.getBoolean("notice-center",true), swipeGestures=prefs.getBoolean("swipe",true)
    )
    fun save(x:BotExperiencePrefs) {
        prefs.edit().putBoolean("visible",x.visible).putBoolean("animate",x.animate)
            .putBoolean("sleep",x.sleep).putBoolean("random",x.randomIdle)
            .putBoolean("theme",x.followTheme).putBoolean("sound",x.sound)
            .putBoolean("haptic",x.haptic).putBoolean("adaptive",x.adaptive)
            .putBoolean("track",x.touchTracking).putString("personality",x.personality.name).putBoolean("notice-center",x.showNotices).putBoolean("swipe",x.swipeGestures).apply()
    }
    companion object {
        fun preferences(context:Context):SharedPreferences =
            context.applicationContext.getSharedPreferences("astra_robot_experience_v1", Context.MODE_PRIVATE)
    }
}

@Composable internal fun rememberBotExperience():BotExperiencePrefs {
    val context=LocalContext.current.applicationContext
    val prefs=remember(context){BotExperienceStore.preferences(context)}
    val store=remember(prefs){BotExperienceStore(prefs)}
    var state by remember(store){mutableStateOf(store.read())}
    DisposableEffect(prefs) {
        val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,_ -> state=store.read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        state=store.read()
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return state
}

internal data class RobotProgress(val completed:Int,val total:Int) {
    init { require(total>0 && completed in 0..total) }
    val fraction:Float get()=completed.toFloat()/total
}
internal data class BotDeviceCondition(val lowRam:Boolean=false, val saver:Boolean=false,
    val lowBattery:Boolean=false, val severeThermal:Boolean=false, val offline:Boolean=false)
internal fun botMotionAllowed(settings:BotExperiencePrefs, device:BotDeviceCondition, systemMotion:Boolean):Boolean =
    settings.visible && settings.animate && systemMotion &&
        settings.personality!=BotPersonality.Minimal &&
        (!settings.adaptive || !(device.lowRam || device.saver || device.lowBattery || device.severeThermal))

internal fun botDeviceCondition(context:Context):BotDeviceCondition {
    val am=context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memory=ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memory)
    val pm=context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val battery=context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val max=battery?.getIntExtra(BatteryManager.EXTRA_SCALE,-1) ?: -1
    val level=battery?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1) ?: -1
    val lowBattery=max>0 && level>=0 && level.toLong()*100/max<15 &&
        (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0) ?: 0)==0
    val severe=Build.VERSION.SDK_INT>=29 && pm!=null &&
        pm.currentThermalStatus>=PowerManager.THERMAL_STATUS_SEVERE
    val cm=context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val offline=runCatching{
        if(cm==null)false else cm.activeNetwork?.let{network->cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)!=true} ?:true
    }.getOrDefault(false)
    return BotDeviceCondition(am?.isLowRamDevice==true || memory.lowMemory,
        pm?.isPowerSaveMode==true,lowBattery,severe,offline)
}
@Composable internal fun rememberBotDeviceCondition(enabled:Boolean):BotDeviceCondition {
    val context=LocalContext.current.applicationContext
    var state by remember { mutableStateOf(BotDeviceCondition()) }
    LaunchedEffect(context,enabled) {
        if(enabled) while(true) {
            state=botDeviceCondition(context)
            delay(30000)
        } else state=BotDeviceCondition()
    }
    return state
}

/** Only existing Android system interaction effects; no generated asset, network, or success cue. */
internal fun botPlatformSound(settings:BotExperiencePrefs,doubleTap:Boolean):Int?=
    if(!settings.visible||!settings.sound)null else if(doubleTap)SoundEffectConstants.NAVIGATION_DOWN else SoundEffectConstants.CLICK

@Composable internal fun rememberBotInteractionFeedback(settings:BotExperiencePrefs):(Boolean)->Unit {
    val view=LocalView.current
    val current by rememberUpdatedState(settings)
    return remember(view){
        { doubleTap:Boolean->
            if(current.visible && current.haptic)view.performHapticFeedback(
                if(doubleTap)HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.VIRTUAL_KEY)
            botPlatformSound(current,doubleTap)?.let{effect->
                if(view.isSoundEffectsEnabled)runCatching{view.playSoundEffect(effect)}
            }
            Unit
        }
    }
}

@Composable internal fun BotExperienceSettingsPanel() {
    val context=LocalContext.current.applicationContext
    val store=remember(context){BotExperienceStore(BotExperienceStore.preferences(context))}
    val current=rememberBotExperience()
    fun save(x:BotExperiencePrefs)=store.save(x)
    @Composable fun option(label:String,tag:String,value:Boolean,update:(Boolean)->Unit) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text(label,Modifier.weight(1f))
            Switch(value,update,Modifier.testTag(tag))
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text("AstraBot personality & privacy",style=MaterialTheme.typography.titleSmall)
        option("Show robot (AI chat stays available)","bot-privacy-visibility",current.visible){save(current.copy(visible=it))}
        option("Animate robot","bot-privacy-animate",current.animate){save(current.copy(animate=it))}
        option("Sleep after inactivity","bot-auto-sleep",current.sleep){save(current.copy(sleep=it))}
        option("Shuffle idle poses","bot-idle-shuffle",current.randomIdle){save(current.copy(randomIdle=it))}
        option("Use interface theme lighting","bot-theme-lighting",current.followTheme){save(current.copy(followTheme=it))}
        option("Follow touch with eyes","bot-eye-tracking",current.touchTracking){save(current.copy(touchTracking=it))}
        option("Robot swipe reactions","bot-swipe-gestures",current.swipeGestures){save(current.copy(swipeGestures=it))}
        option("Android interaction sounds (respects device sound settings)","bot-local-sound",current.sound){save(current.copy(sound=it))}
        option("Robot interaction haptics","bot-local-haptic",current.haptic){save(current.copy(haptic=it))}
        option("Robot local status & guides","bot-privacy-notices",current.showNotices){save(current.copy(showNotices=it))}
        option("Reduce animation on low battery, memory or heat","bot-adaptive-quality",current.adaptive){save(current.copy(adaptive=it))}
        Text("Personality",style=MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            BotPersonality.entries.forEach { personality ->
                FilterChip(current.personality==personality,{save(current.copy(personality=personality))},{Text(personality.label)})
            }
        }
        Text("These settings are local. Robot gestures never send prompts or run tools. Important approvals and build errors remain available.",style=MaterialTheme.typography.bodySmall)
    }
}


internal fun robotSwipePose(dx:Float,dy:Float,minDistance:Float,duration:Long):MascotPose? {
    if(!dx.isFinite()||!dy.isFinite()||!minDistance.isFinite()||minDistance<=0||duration !in 40L..350L)return null
    val x=abs(dx);val y=abs(dy)
    return when{
       x>=minDistance && x>y*1.4f -> if(dx>0)MascotPose.Wave else MascotPose.Curious
       y>=minDistance && y>x*1.4f -> if(dy<0)MascotPose.Stretch else MascotPose.Sleepy
       else->null
    }
}
internal fun robotGazeVector(from:Offset?,to:Offset?):Offset?{
    if(from==null||to==null)return null
    val dx=to.x-from.x;val dy=to.y-from.y
    if(!dx.isFinite()||!dy.isFinite())return null
    val scale=maxOf(abs(dx),abs(dy))
    if(scale<1f)return null
    return Offset((dx/scale).coerceIn(-1f,1f),(dy/scale).coerceIn(-1f,1f))
}
internal val RobotGazeKey=androidx.compose.ui.semantics.SemanticsPropertyKey<String>("AstraBotGazeDirection")
internal fun robotGazeDirection(v:Offset?):String=when{
    v==null->"center"
    abs(v.x)>abs(v.y)->if(v.x>0)"right" else "left"
    else->if(v.y>0)"down" else "up"
}
