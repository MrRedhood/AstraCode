package com.astracode.app

import android.content.Context
import android.content.SharedPreferences
import com.astracode.ui.screens.FileOrder
import com.astracode.ui.theme.WorkspaceAppearance
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

/** Explicit presentation-only allowlist; no keys, endpoints, workspace paths, chats or permissions. */
internal data class AstraPortableExperience(
    val appearance:WorkspaceAppearance,val experience:AstraExperiencePrefs,val workspace:AstraWorkspaceOptions,
    val robot:BotExperiencePrefs,val designs:List<ScreenDesign>,val lowMode:Boolean,val editor:LocalEditorAppearance?=null
){
    init{
        require(designs.map{it.screen}.toSet()==DesignScreen.entries.toSet()&&designs.size==DesignScreen.entries.size)
        require(designs.all{design->design.labels.values.all{cleaned(it)==it}})
        require(!workspace.shareArchitectureMemory)
    }
    fun encode():String=JSONObject().put("version",if(editor==null)1 else 2).put("appearance",JSONObject(appearance.encode())).put("experience",JSONObject(experience.encode()))
        .put("workspace",JSONObject().put("tab",workspace.tabSpaces).put("minimap",workspace.compactMinimap).put("miniRobot",workspace.miniEditorMascot)
            .put("syntax",workspace.localSyntaxChecks).put("sort",workspace.explorerSort.name).put("dotfiles",workspace.explorerDotfiles)
            .put("terminalFont",workspace.terminalFont).put("scrollback",workspace.terminalScrollback).put("terminalKeys",workspace.terminalQuickKeys)
            .put("tokens",workspace.chatTokens).put("comparisonLimit",workspace.parallelComparisonLimit).put("idle",workspace.idleGestures)
            .put("accent",workspace.mascotAccent.name).put("accessory",workspace.mascotAccessory.name)
            .put("idleSequence",idlePoseSequenceEncode(workspace.idleSequence)).put("terminalRobot",workspace.terminalMascot))
        .put("robot",JSONObject().put("visible",robot.visible).put("animate",robot.animate).put("sleep",robot.sleep)
            .put("randomIdle",robot.randomIdle).put("followTheme",robot.followTheme).put("sound",robot.sound).put("haptic",robot.haptic)
            .put("adaptive",robot.adaptive).put("touchTracking",robot.touchTracking).put("personality",robot.personality.name))
        .put("designs",JSONArray(designs.sortedBy{it.screen.ordinal}.map{JSONObject(it.encode())})).put("lowMode",lowMode)
        .apply{editor?.let{put("editor",JSONObject(PortableEditorAppearance.encode(it)))}}.toString(2)
    companion object{
        fun decode(raw:String):AstraPortableExperience{
            require(raw.toByteArray().size in 1..65536&&ContractJson(raw,65536).parse() is Map<*,*>)
            val o=JSONObject(raw)
            val version=o.get("version") as? Int?:error("Invalid settings version")
            require(version in 1..2)
            val fields=setOf("version","appearance","experience","workspace","robot","designs","lowMode")
            require(o.keys().asSequence().toSet()==if(version==2)fields+"editor" else fields)
            val w=o.getJSONObject("workspace")
            require(w.keys().asSequence().toSet()==setOf("tab","minimap","miniRobot","syntax","sort","dotfiles","terminalFont","scrollback","terminalKeys","tokens","comparisonLimit","idle","accent","accessory","idleSequence","terminalRobot"))
            val idle=idlePoseSequenceDecode(w.getString("idleSequence"))
            require(idlePoseSequenceEncode(idle)==w.getString("idleSequence"))
            val options=AstraWorkspaceOptions(tabSpaces=w.get("tab") as Int,compactMinimap=w.get("minimap") as Boolean,
                miniEditorMascot=w.get("miniRobot") as Boolean,localSyntaxChecks=w.get("syntax") as Boolean,
                explorerSort=FileOrder.valueOf(w.getString("sort")),explorerDotfiles=w.get("dotfiles") as Boolean,
                terminalFont=w.get("terminalFont") as Int,terminalScrollback=w.get("scrollback") as Int,
                terminalQuickKeys=w.get("terminalKeys") as Boolean,chatTokens=w.get("tokens") as Boolean,
                parallelComparisonLimit=w.get("comparisonLimit") as Int,shareArchitectureMemory=false,idleGestures=w.get("idle") as Boolean,
                mascotAccent=RobotAccent.valueOf(w.getString("accent")),mascotAccessory=RobotAccessory.valueOf(w.getString("accessory")),
                idleSequence=idle,terminalMascot=w.get("terminalRobot") as Boolean)
            require(options.tabSpaces in setOf(0,2,4,8)&&options.terminalFont in 10..24&&options.terminalScrollback in setOf(1000,3000,5000)&&options.parallelComparisonLimit in 1..3)
            val b=o.getJSONObject("robot")
            require(b.keys().asSequence().toSet()==setOf("visible","animate","sleep","randomIdle","followTheme","sound","haptic","adaptive","touchTracking","personality"))
            val bot=BotExperiencePrefs(visible=b.get("visible") as Boolean,animate=b.get("animate") as Boolean,sleep=b.get("sleep") as Boolean,
                randomIdle=b.get("randomIdle") as Boolean,followTheme=b.get("followTheme") as Boolean,sound=b.get("sound") as Boolean,
                haptic=b.get("haptic") as Boolean,adaptive=b.get("adaptive") as Boolean,touchTracking=b.get("touchTracking") as Boolean,
                personality=BotPersonality.valueOf(b.getString("personality")))
            val layouts=o.getJSONArray("designs");require(layouts.length()==DesignScreen.entries.size)
            val designs=(0 until layouts.length()).map{index->
                val d=layouts.getJSONObject(index)
                ScreenDesign.decode(d.toString(),DesignScreen.valueOf(d.getString("screen")))
            }
            return AstraPortableExperience(WorkspaceAppearance.decode(o.getJSONObject("appearance").toString().byteInputStream()),
                AstraExperiencePrefs.decode(o.getJSONObject("experience").toString()),options,bot,designs,o.get("lowMode") as Boolean,
                if(version==2)PortableEditorAppearance.decode(o.getJSONObject("editor").toString()) else null)
        }
    }
}
internal fun readAstraPortableExperience(input:InputStream):AstraPortableExperience{
    val bytes=ByteArray(65537);var count=0
    while(count<bytes.size){val n=input.read(bytes,count,bytes.size-count);if(n<0)break;require(n>0);count+=n}
    require(count in 1..65536){"Settings document exceeds 64 KiB."}
    return AstraPortableExperience.decode(bytes.decodeToString(0,count,throwOnInvalidSequence=true))
}
internal fun captureAstraPortableExperience(context:Context,appearance:SharedPreferences,settings:AstraWorkspaceSettings,designs:AstraDesignStore)=
    AstraPortableExperience(WorkspaceAppearance.read(appearance),AstraExperienceStore.read(context),
        settings.options.copy(shareArchitectureMemory=false),BotExperienceStore(BotExperienceStore.preferences(context)).read(),
        DesignScreen.entries.map{designs[it]},settings.pocketLowMode(),EditorAppearancePrefs.load(context))
internal fun applyAstraPortableExperience(bundle:AstraPortableExperience,context:Context,appearance:SharedPreferences,
    settings:AstraWorkspaceSettings,designs:AstraDesignStore){
    val previous=captureAstraPortableExperience(context,appearance,settings,designs)
    // Different existing UI stores are deliberately kept separate. Durable previous bundle allows recovery after an interrupted import.
    check(AstraExperienceStore.prefs(context).edit().putString("previous-portable",previous.encode()).commit())
    fun applyExact(x:AstraPortableExperience){
        x.appearance.write(appearance,backup=true)
        AstraExperienceStore.save(context,x.experience)
        settings.save(x.workspace.copy(shareArchitectureMemory=settings.options.shareArchitectureMemory))
        settings.savePocketLowMode(x.lowMode)
        val botStore=BotExperienceStore(BotExperienceStore.preferences(context))
        botStore.save(x.robot.copy(showNotices=botStore.read().showNotices,swipeGestures=botStore.read().swipeGestures))
        x.editor?.let{EditorAppearancePrefs.save(context,it)}
        x.designs.forEach(designs::apply)
    }
    try{applyExact(bundle)}catch(error:Exception){
        runCatching{applyExact(previous)}
        throw error
    }
}
