package com.astracode.app

import com.astracode.ui.theme.WorkspaceAppearance
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AstraExperienceTest{
    @Test fun validatesColorContrastAndPortablePrefs(){
        assertEquals(21.0,experienceContrast("#000000","#FFFFFF"),0.0001)
        assertFalse(experienceContrastValid("#111111","#101010","#111111","#101010"))
        val original=AstraExperiencePrefs(profile=ExperienceProfile.BATTERY,focus=true,customColors=true,
            accent="#D1ABFF",surface="#080812",foreground="#F5F2FF",icon="#C3BDD9",
            font=ExperienceFont.MONOSPACE,uiScale=110,shape=ExperienceShape.ROUND,disabled=setOf(ExperienceModule.VISUAL))
        assertEquals(original,AstraExperiencePrefs.decode(original.encode()))
        assertFalse(experienceStudioAllowed(StudioPage.VISUAL,original))
        assertTrue(experienceStudioAllowed(StudioPage.BUILD,original))
        assertFalse(experienceSystemAllowed(AstraSystem.CANVAS,original))
        assertTrue(experienceSystemAllowed(AstraSystem.SHIELD,original))
        assertTrue(runCatching{AstraExperiencePrefs.decode(JSONObject(original.encode()).put("apiKey","not-exportable").toString())}.isFailure)
    }
    @Test fun profilesAndMotionRespectMeasuredDeviceAndAccessibility(){
        val normal=PocketResourceSample(8,4096,8192,false,75,false,false,0,5000,64000,40960,100,1000)
        val base=AstraExperiencePrefs()
        assertTrue(experienceDecorativeMotionAllowed(base,normal,true))
        assertFalse(experienceDecorativeMotionAllowed(base,normal,false))
        assertFalse(experienceDecorativeMotionAllowed(base,normal.copy(thermal=2),true))
        assertFalse(experienceDecorativeMotionAllowed(base,normal.copy(battery=10),true))
        assertFalse(experienceDecorativeMotionAllowed(base,normal.copy(availableMiB=200),true))
        assertFalse(experienceDecorativeMotionAllowed(base.copy(focus=true),normal,true))
        assertFalse(experienceDecorativeMotionAllowed(base.copy(profile=ExperienceProfile.PERFORMANCE),normal,true))
        val opts=AstraWorkspaceOptions(terminalScrollback=5000,parallelComparisonLimit=3,miniEditorMascot=true)
        val effective=effectiveExperienceOptions(opts,base.copy(profile=ExperienceProfile.BATTERY),false)
        assertEquals(1000,effective.terminalScrollback)
        assertEquals(1,effective.parallelComparisonLimit)
        assertFalse(effective.miniEditorMascot)
        assertEquals(5000,opts.terminalScrollback)
        assertTrue(effectiveExperienceOptions(opts,base.copy(profile=ExperienceProfile.DEBUGGING),false).localSyntaxChecks)
    }
    @Test fun searchReturnsRealSettingCategoryAndRejectsUnknown(){
        assertEquals(experienceSettingCatalog,searchExperienceSettings(""))
        assertEquals("Workspace controls",searchExperienceSettings("terminal scrollback").first().category)
        assertEquals("Experience",searchExperienceSettings("feature control").first().category)
        assertTrue(searchExperienceSettings("nonsense-no-match").isEmpty())
    }
    @Test fun presentationBundleRoundTripsAndRejectsSensitiveOrInvalidFields(){
        val bundle=AstraPortableExperience(WorkspaceAppearance(),AstraExperiencePrefs(profile=ExperienceProfile.PERFORMANCE),
            AstraWorkspaceOptions(terminalFont=20,shareArchitectureMemory=false),
            BotExperiencePrefs(personality=BotPersonality.Calm),DesignScreen.entries.map{ScreenDesign(it)},true)
        val encoded=bundle.encode()
        assertEquals(bundle,AstraPortableExperience.decode(encoded))
        assertFalse(encoded.contains("shareArchitectureMemory"))
        assertFalse(encoded.contains("workspaceId"))
        assertTrue(runCatching{AstraPortableExperience.decode(JSONObject(encoded).put("provider_key","SECRET").toString())}.isFailure)
        val changed=JSONObject(encoded)
        changed.getJSONObject("workspace").put("shareArchitectureMemory",true)
        assertTrue(runCatching{AstraPortableExperience.decode(changed.toString())}.isFailure)
        assertTrue(runCatching{readAstraPortableExperience(ByteArray(65537).inputStream())}.isFailure)
    }
}
