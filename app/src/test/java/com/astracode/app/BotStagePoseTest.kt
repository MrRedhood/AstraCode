package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class BotStagePoseTest{
    @Test fun devicePriorityIsObserved(){
        assertNull(idleEnvironmentPose(BotDeviceCondition()))
        assertEquals(MascotPose.Offline,idleEnvironmentPose(BotDeviceCondition(offline=true)))
        assertEquals(MascotPose.LowBattery,idleEnvironmentPose(BotDeviceCondition(offline=true,lowBattery=true)))
        assertEquals(MascotPose.Overheated,idleEnvironmentPose(BotDeviceCondition(offline=true,lowBattery=true,severeThermal=true)))
    }
    @Test fun onlyLiveActualMissionStagesMapToActivity(){
        val state=MissionState(MissionSpec(),"goal","fixture")
        assertEquals(MascotPose.Testing,missionStagePose(state.copy(phase=MissionPhase.TEST),true))
        assertEquals(MascotPose.Reviewing,missionStagePose(state.copy(phase=MissionPhase.REVIEW),true))
        assertEquals(MascotPose.Team,missionStagePose(state.copy(phase=MissionPhase.IMPLEMENT,pass=1),true))
        assertEquals(MascotPose.Repairing,missionStagePose(state.copy(phase=MissionPhase.IMPLEMENT,pass=1,failure="Test failed"),true))
        assertNull(missionStagePose(state.copy(phase=MissionPhase.DONE),true))
        assertNull(missionStagePose(state.copy(phase=MissionPhase.TEST,running=false),true))
        assertNull(missionStagePose(state.copy(phase=MissionPhase.TEST),false))
        MissionPhase.entries.forEach{phase->assertNotEquals(MascotPose.Success,missionStagePose(state.copy(phase=phase),true))}
    }
}
