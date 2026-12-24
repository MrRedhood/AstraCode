package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class BotExperienceTest {
    @Test fun platformSoundsRequireExplicitVisibleOptIn(){
        val defaults=BotExperiencePrefs()
        assertNull(botPlatformSound(defaults,false))
        assertNull(botPlatformSound(defaults.copy(sound=true,visible=false),true))
        assertEquals(android.view.SoundEffectConstants.CLICK,botPlatformSound(defaults.copy(sound=true),false))
        assertEquals(android.view.SoundEffectConstants.NAVIGATION_DOWN,botPlatformSound(defaults.copy(sound=true),true))
    }
    @Test fun noAnimationWhenUserOrSystemDisablesIt() {
        val normal=BotExperiencePrefs()
        assertTrue(botMotionAllowed(normal,BotDeviceCondition(),true))
        assertFalse(botMotionAllowed(normal.copy(visible=false),BotDeviceCondition(),true))
        assertFalse(botMotionAllowed(normal.copy(animate=false),BotDeviceCondition(),true))
        assertFalse(botMotionAllowed(normal,BotDeviceCondition(),false))
        assertFalse(botMotionAllowed(normal.copy(personality=BotPersonality.Minimal),BotDeviceCondition(),true))
    }
    @Test fun progressIsBoundedAndNeverInferred() {
        assertEquals(.25f,RobotProgress(1,4).fraction,0f)
        assertEquals(1f,RobotProgress(4,4).fraction,0f)
        assertThrows(IllegalArgumentException::class.java){RobotProgress(5,4)}
        assertThrows(IllegalArgumentException::class.java){RobotProgress(0,0)}
    }
    @Test fun adaptationReducesMotionButNeverOverridesPrivacy() {
        val normal=BotExperiencePrefs()
        listOf(BotDeviceCondition(lowRam=true),BotDeviceCondition(saver=true),
            BotDeviceCondition(lowBattery=true),BotDeviceCondition(severeThermal=true)).forEach {
            assertFalse(botMotionAllowed(normal,it,true))
            assertTrue(botMotionAllowed(normal.copy(adaptive=false),it,true))
            assertFalse(botMotionAllowed(normal.copy(adaptive=false,animate=false),it,true))
        }
        assertFalse(normal.sound)
        assertFalse(normal.haptic)
        assertEquals(BotPersonality.Playful,BotPersonality.read("unknown"))
    }
}

