package com.astracode.app

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class AstraExperienceModulesTest{
    @Test fun independentOptionalRoutesAndMigrationKeepProtection(){
        val prefs=AstraExperiencePrefs(disabled=setOf(ExperienceModule.MAINTENANCE,ExperienceModule.PREVIEW,ExperienceModule.SNAPSHOTS),
            navigationIcons=ExperienceNavigationIcons.FILLED)
        assertFalse(experienceWorkbenchAllowed("Maintenance",prefs))
        assertTrue(experienceWorkbenchAllowed("Quality",prefs))
        assertTrue(experienceWorkbenchAllowed("Snapshots",prefs))
        assertTrue(experienceWorkbenchAllowed("Project",prefs))
        assertTrue(experienceWorkbenchAllowed("Builds",prefs))
        assertFalse(experienceStudioAllowed(StudioPage.PREVIEW,prefs))
        assertTrue(experienceStudioAllowed(StudioPage.SOURCE,prefs))
        assertTrue(experienceSystemAllowed(AstraSystem.SHIELD,prefs))
        assertFalse(experienceWorkbenchAllowed("Automation",prefs.copy(disabled=setOf(ExperienceModule.AUTOMATION))))
        assertFalse(experienceStudioAllowed(StudioPage.INSPECT,prefs.copy(disabled=setOf(ExperienceModule.ANALYZE))))
        assertEquals(prefs,AstraExperiencePrefs.decode(prefs.encode()))
        val old=JSONObject(prefs.encode()).put("version",2).put("disabled",JSONArray(listOf("QUALITY"))).apply{remove("navigationIcons")}
        val upgraded=AstraExperiencePrefs.decode(old.toString())
        assertFalse(experienceWorkbenchAllowed("Maintenance",upgraded))
        assertFalse(experienceWorkbenchAllowed("Quality",upgraded))
        assertEquals(ExperienceNavigationIcons.OUTLINED,upgraded.navigationIcons)
        assertTrue(experienceWorkbenchAllowed("Snapshots",upgraded))
    }
}
