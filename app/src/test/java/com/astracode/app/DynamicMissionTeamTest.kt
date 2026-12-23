package com.astracode.app
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiWorker
import org.junit.Assert.*
import org.junit.Test

class DynamicMissionTeamTest{
    @Test fun projectSpecificRosterUsesConfiguredRolesWithoutDedicatedFallback(){
        val workers=listOf(AiWorker("Android developer",AiProvider.OPENAI,"developer",""),
            AiWorker("Test specialist",AiProvider.GOOGLE_GEMINI,"tester",""),
            AiWorker("UI designer",AiProvider.ANTHROPIC,"designer",""),
            AiWorker("Fallback",AiProvider.GROQ,"fallback",""))
        val files=mapOf("app/src/main/ui/Main.kt" to "class Main","app/build.gradle.kts" to "plugins {}")
        val team=assembleMissionTeam("Improve screen and Gradle build",files,workers)
        assertEquals(setOf(ProjectSpecialty.General,ProjectSpecialty.Tests,ProjectSpecialty.Ui,ProjectSpecialty.Build),team.roster.keys)
        assertEquals(dynamicWorkerKey(workers[0]),team.roster[ProjectSpecialty.General])
        assertEquals(dynamicWorkerKey(workers[1]),team.roster[ProjectSpecialty.Tests])
        assertEquals(dynamicWorkerKey(workers[2]),team.roster[ProjectSpecialty.Ui])
        assertEquals("primary",team.roster[ProjectSpecialty.Build])
        assertEquals(team,DynamicMissionTeam.decode(team.encode()))
        assertEquals(workers.take(3).toSet(),team.selectedWorkers(workers).toSet())
        assertTrue(runCatching{team.selectedWorkers(workers.drop(1))}.isFailure)
    }
    @Test fun primaryOnlyTeamStillHasDistinctRuntimeSpecialties(){
        val team=assembleMissionTeam("Write project documentation",mapOf("README.md" to "# App"),emptyList())
        assertTrue(ProjectSpecialty.Docs in team.roster)
        assertTrue(team.roster.values.all{it=="primary"})
        assertTrue(team.selectedWorkers(emptyList()).isEmpty())
    }
}
