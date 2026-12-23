package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class MissionTestPlanningTest{
    @Test fun androidProductionRequiresRunnableJvmTests(){
        val spec=MissionSpec(GoalTarget.APK)
        val production=Assignment("App",listOf("app/src/main/java/Main.kt"))
        val ui=Assignment("UI",listOf("app/src/androidTest/java/UiTest.kt"))
        val unit=Assignment("Unit",listOf("app/src/test/java/MainTest.kt"))
        assertTrue(missionMissingTestPlan(spec,listOf(production)))
        assertTrue(missionMissingTestPlan(spec,listOf(production,ui)))
        assertFalse(missionMissingTestPlan(spec,listOf(production,unit)))
        assertTrue(missionMissingTestChanges(spec,listOf(Revision(production.paths.first(),null,"class Main"))))
        assertFalse(missionMissingTestChanges(spec,listOf(Revision(production.paths.first(),null,"class Main"),Revision(unit.paths.first(),null,"class MainTest"))))
        assertTrue(missionMissingTestChanges(spec,listOf(Revision(production.paths.first(),null,"class Main"),Revision(unit.paths.first(),"same","same"))))
    }
    @Test fun languageTargetsUseOwnDiscoverableTestsAndCustomIsUnchanged(){
        assertTrue(missionMissingTestPlan(MissionSpec(GoalTarget.NODE),listOf(Assignment("App",listOf("src/main.js")))))
        assertFalse(missionMissingTestPlan(MissionSpec(GoalTarget.NODE),listOf(Assignment("App",listOf("src/main.js","src/main.test.mjs")))))
        assertFalse(missionMissingTestPlan(MissionSpec(GoalTarget.PYTHON),listOf(Assignment("App",listOf("main.py","test_main.py")))))
        assertFalse(missionMissingTestPlan(MissionSpec(GoalTarget.CUSTOM),listOf(Assignment("App",listOf("Main.kt")))))
    }
}
