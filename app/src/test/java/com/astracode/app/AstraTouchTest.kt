package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AstraTouchTest{
    @Test fun migratesEarlierExperienceAndRejectsUnrecognizedTouchValues(){
        val original=AstraExperiencePrefs(profile=ExperienceProfile.DEBUGGING,focus=true)
        val legacy=JSONObject(original.encode()).put("version",1)
        listOf("reach","touchHaptic","nativePointer","navigationIcons").forEach{legacy.remove(it)}
        assertEquals(original,AstraExperiencePrefs.decode(legacy.toString()))
        val updated=original.copy(reach=ExperienceReach.RIGHT,touchHaptic=true,nativePointer=false)
        assertEquals(updated,AstraExperiencePrefs.decode(updated.encode()))
        val oldV2=JSONObject(updated.encode()).put("version",2).apply{remove("navigationIcons")}
        assertEquals(updated,AstraExperiencePrefs.decode(oldV2.toString()))
        assertTrue(runCatching{AstraExperiencePrefs.decode(JSONObject(updated.encode()).put("reach","UNKNOWN").toString())}.isFailure)
        assertTrue(runCatching{AstraExperiencePrefs.decode(JSONObject(updated.encode()).put("touchHaptic","true").toString())}.isFailure)
        assertEquals("Experience",searchExperienceSettings("stylus").first().category)
    }
}
