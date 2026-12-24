package com.astracode.app

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow

internal enum class ExperienceProfile(val label:String){CODING("Coding"),DEBUGGING("Debugging"),PERFORMANCE("Performance"),BATTERY("Battery saving")}
internal enum class ExperienceMotion(val label:String){ADAPTIVE("Adaptive"),REDUCED("Reduced"),NONE("Minimal motion")}
internal enum class ExperienceNavigationIcons(val label:String){OUTLINED("Outlined"),FILLED("Filled")}
internal enum class ExperienceReach(val label:String){OFF("Off"),LEFT("Left-handed"),RIGHT("Right-handed")}
internal enum class ExperienceFont(val label:String){SYSTEM("System"),SERIF("Serif"),MONOSPACE("Monospace")}
internal enum class ExperienceShape(val label:String,val radius:Int){SHARP("Sharp",3),STANDARD("Standard",14),ROUND("Round",24)}
internal enum class ExperienceModule(val label:String,val description:String){
    VISUAL("Visual design","Visual studio and user-initiated AstraCanvas tasks"),
    AGENTS("Agent studio","Dedicated agent studio and categorized agent tasks"),
    EXTENSIONS("Extensions","Extension shelf and categorized integration tasks"),
    DEVICES("Device lab","Workbench device tools; manual core build remains available"),
    SERVICES("Services & deployment","Workbench deployment/service panel and categorized deployment tasks"),
    QUALITY("Quality panel","Hide optional quality panel; security checks are unchanged"),
    MAINTENANCE("Maintenance panel","Hide optional engineering maintenance tools; core security and recovery remain"),
    SNAPSHOTS("Snapshot history","Hide optional snapshot history; protection and recovery controls stay visible"),
    AUTOMATION("Automation panel","Hide the local workflow editor; does not cancel authorized workflows"),
    PREVIEW("Preview studio","Hide the optional preview studio"),
    ANALYZE("Analyze studio","Hide the optional analysis studio"),
    OPERATING("Activity overview panel","Hide optional Operating dashboard; actual audit records retained")
}
internal data class AstraExperiencePrefs(
    val profile:ExperienceProfile=ExperienceProfile.CODING,val focus:Boolean=false,
    val motion:ExperienceMotion=ExperienceMotion.ADAPTIVE,
    val customColors:Boolean=false,val accent:String="#D1ABFF",val surface:String="#080812",
    val foreground:String="#F5F2FF",val icon:String="#C3BDD9",
    val font:ExperienceFont=ExperienceFont.SYSTEM,val uiScale:Int=100,val shape:ExperienceShape=ExperienceShape.STANDARD,
    val disabled:Set<ExperienceModule> = emptySet(),
    val reach:ExperienceReach=ExperienceReach.OFF,val touchHaptic:Boolean=false,val nativePointer:Boolean=true,
    val navigationIcons:ExperienceNavigationIcons=ExperienceNavigationIcons.OUTLINED
){
    init {
        require(uiScale in 90..120)
        require(listOf(accent,surface,foreground,icon).all{it.matches(Regex("#[0-9A-F]{6}"))})
        require(!customColors||experienceContrastValid(accent,surface,foreground,icon)){"Core text, icon and accent contrast must be at least 4.5:1."}
    }
    fun encode():String=JSONObject().put("version",3).put("profile",profile.name).put("focus",focus).put("motion",motion.name)
        .put("customColors",customColors).put("accent",accent).put("surface",surface).put("foreground",foreground)
        .put("icon",icon).put("font",font.name).put("uiScale",uiScale).put("shape",shape.name)
        .put("disabled",JSONArray(disabled.map{it.name}.sorted())).put("reach",reach.name)
        .put("touchHaptic",touchHaptic).put("nativePointer",nativePointer).put("navigationIcons",navigationIcons.name).toString()
    companion object{
        fun decode(raw:String):AstraExperiencePrefs{
            require(raw.length in 1..8192&&ContractJson(raw,8192).parse() is Map<*,*>)
            val o=JSONObject(raw)
            val version=o.get("version")
            require(version==1||version==2||version==3)
            val original=setOf("version","profile","focus","motion","customColors","accent","surface","foreground","icon","font","uiScale","shape","disabled")
            val touchFields=setOf("reach","touchHaptic","nativePointer")
            require(o.keys().asSequence().toSet()==when(version){1->original;2->original+touchFields;else->original+touchFields+"navigationIcons"})
            val modules=o.getJSONArray("disabled")
            require(modules.length()<=ExperienceModule.entries.size)
            val values=(0 until modules.length()).map{ExperienceModule.valueOf(modules.getString(it))}
            require(values.distinct()==values)
            return AstraExperiencePrefs(ExperienceProfile.valueOf(o.getString("profile")),o.get("focus") as Boolean,
                ExperienceMotion.valueOf(o.getString("motion")),o.get("customColors") as Boolean,
                o.getString("accent"),o.getString("surface"),o.getString("foreground"),o.getString("icon"),
                ExperienceFont.valueOf(o.getString("font")),o.get("uiScale") as Int,ExperienceShape.valueOf(o.getString("shape")),values.toSet().let{
                    if(version!=3&&ExperienceModule.QUALITY in it)it+ExperienceModule.MAINTENANCE else it
                },
                if(version==1)ExperienceReach.OFF else ExperienceReach.valueOf(o.getString("reach")),
                if(version==1)false else o.get("touchHaptic") as Boolean,
                if(version==1)true else o.get("nativePointer") as Boolean,
                if(version!=3)ExperienceNavigationIcons.OUTLINED else ExperienceNavigationIcons.valueOf(o.getString("navigationIcons")))
        }
    }
}
private fun channels(hex:String):List<Int>{
    require(hex.matches(Regex("#[0-9A-F]{6}")))
    return listOf(1,3,5).map{hex.substring(it,it+2).toInt(16)}
}
internal fun experienceLuminance(hex:String):Double{
    val values=channels(hex).map{channel->val x=channel/255.0;if(x<=0.04045)x/12.92 else ((x+0.055)/1.055).pow(2.4)}
    return 0.2126*values[0]+0.7152*values[1]+0.0722*values[2]
}
internal fun experienceContrast(a:String,b:String):Double{
    val x=experienceLuminance(a);val y=experienceLuminance(b)
    return (maxOf(x,y)+0.05)/(minOf(x,y)+0.05)
}
internal fun experienceMix(a:String,b:String,fraction:Double):String{
    require(fraction in 0.0..1.0)
    return "#"+channels(a).zip(channels(b)).joinToString(""){(x,y)->
        (x*(1-fraction)+y*fraction).toInt().coerceIn(0,255).toString(16).padStart(2,'0').uppercase()
    }
}
internal fun experienceContrastValid(accent:String,surface:String,text:String,icon:String):Boolean = runCatching{
    val raised=experienceMix(surface,text,0.06)
    listOf(accent,text,icon).all{experienceContrast(it,surface)>=4.5&&experienceContrast(it,raised)>=4.5}
}.getOrDefault(false)
internal object AstraExperienceStore{
    const val PREFS="astra-experience-v1"
    const val KEY="settings"
    fun prefs(context:Context):SharedPreferences=context.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    fun read(context:Context)=runCatching{prefs(context).getString(KEY,null)?.let{AstraExperiencePrefs.decode(it)}}.getOrNull()?:AstraExperiencePrefs()
    fun save(context:Context,value:AstraExperiencePrefs){
        check(prefs(context).edit().putString(KEY,value.encode()).commit()){"Experience settings could not be saved."}
    }
}
internal val LocalAstraExperience=staticCompositionLocalOf{AstraExperiencePrefs()}
internal val LocalAstraMotionAllowed=staticCompositionLocalOf{true}
@Composable internal fun rememberAstraExperience():AstraExperiencePrefs{
    val context=LocalContext.current.applicationContext
    val prefs=remember(context){AstraExperienceStore.prefs(context)}
    var value by remember(prefs){mutableStateOf(AstraExperienceStore.read(context))}
    DisposableEffect(prefs){
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,key->if(key==AstraExperienceStore.KEY)value=AstraExperienceStore.read(context)}
        prefs.registerOnSharedPreferenceChangeListener(listener)
        value=AstraExperienceStore.read(context)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return value
}
internal fun experienceProfileLow(profile:ExperienceProfile)=profile in setOf(ExperienceProfile.PERFORMANCE,ExperienceProfile.BATTERY)
internal fun experienceDecorativeMotionAllowed(settings:AstraExperiencePrefs,sample:PocketResourceSample?,systemMotion:Boolean):Boolean{
    if(!systemMotion||settings.focus||settings.motion!=ExperienceMotion.ADAPTIVE||experienceProfileLow(settings.profile))return false
    sample?:return false
    return !sample.lowMemory&&sample.availableMiB>=512&&!sample.saver&&
        (sample.charging||sample.battery?.let{it>=25}!=false)&&(sample.thermal?.let{it<2}!=false)
}
@Composable internal fun rememberAstraMotionAllowed(settings:AstraExperiencePrefs):Boolean{
    val context=LocalContext.current.applicationContext
    var sample by remember{mutableStateOf<PocketResourceSample?>(null)}
    var systemMotion by remember{mutableStateOf(ValueAnimator.areAnimatorsEnabled())}
    LaunchedEffect(context,settings.motion,settings.focus,settings.profile){
        if(settings.motion==ExperienceMotion.ADAPTIVE&&!settings.focus&&!experienceProfileLow(settings.profile)){
            while(true){
                systemMotion=ValueAnimator.areAnimatorsEnabled()
                sample=withContext(Dispatchers.IO){runCatching{pocketResourceSample(context)}.getOrNull()}
                delay(10000)
            }
        }else sample=null
    }
    return experienceDecorativeMotionAllowed(settings,sample,systemMotion)
}
internal fun effectiveExperienceOptions(base:AstraWorkspaceOptions,settings:AstraExperiencePrefs,manualLow:Boolean):AstraWorkspaceOptions{
    val low=manualLow||experienceProfileLow(settings.profile)
    val reduced=pocketEffectiveUiOptions(base,low)
    return reduced.copy(localSyntaxChecks=reduced.localSyntaxChecks||settings.profile==ExperienceProfile.DEBUGGING,
        terminalQuickKeys=reduced.terminalQuickKeys||settings.profile==ExperienceProfile.DEBUGGING,
        miniEditorMascot=reduced.miniEditorMascot&&!settings.focus,idleGestures=reduced.idleGestures&&!settings.focus)
}
internal fun experienceStudioAllowed(page:StudioPage,settings:AstraExperiencePrefs)=when(page){
    StudioPage.VISUAL->ExperienceModule.VISUAL !in settings.disabled
    StudioPage.AGENTS->ExperienceModule.AGENTS !in settings.disabled
    StudioPage.EXTENSIONS->ExperienceModule.EXTENSIONS !in settings.disabled
    StudioPage.PREVIEW->ExperienceModule.PREVIEW !in settings.disabled
    StudioPage.INSPECT->ExperienceModule.ANALYZE !in settings.disabled
    else->true
}
internal fun experienceWorkbenchAllowed(page:String,settings:AstraExperiencePrefs):Boolean{
    val module=when(page){
        "Agents"->ExperienceModule.AGENTS;"Devices"->ExperienceModule.DEVICES;"Services"->ExperienceModule.SERVICES
        "Quality"->ExperienceModule.QUALITY;"Maintenance"->ExperienceModule.MAINTENANCE
        "Automation"->ExperienceModule.AUTOMATION;"Operating"->ExperienceModule.OPERATING
        else->null
    }
    return module==null||module !in settings.disabled
}
internal fun experienceSystemAllowed(system:AstraSystem,settings:AstraExperiencePrefs)=when(system){
    AstraSystem.CANVAS->ExperienceModule.VISUAL !in settings.disabled
    AstraSystem.SWARM->ExperienceModule.AGENTS !in settings.disabled
    AstraSystem.BRIDGE->ExperienceModule.EXTENSIONS !in settings.disabled
    AstraSystem.LAB->ExperienceModule.DEVICES !in settings.disabled
    AstraSystem.DEPLOY->ExperienceModule.SERVICES !in settings.disabled
    else->true
}
