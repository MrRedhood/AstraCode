package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DeploymentPipelineTest {
    private val pipeline=DeploymentPipeline("internal",FlagEnvironment.DEVELOPMENT,"fixture",
        "build command","test command","build/output.bin","deploy command","smoke command")
    @Test fun roundTripAndMandatoryDependencyPathsCannotBeRemoved() {
        assertEquals(pipeline,DeploymentPipeline.decode(pipeline.encode()))
        assertTrue(runCatching{pipeline.copy(dependencies=listOf(emptySet(),setOf(1),emptySet(),setOf(1,2,3),setOf(4))).validate()}.isFailure)
        assertTrue(runCatching{pipeline.copy(dependencies=listOf(emptySet(),setOf(1),setOf(1),setOf(3),setOf(4))).validate()}.isFailure)
        assertTrue(runCatching{pipeline.copy(dependencies=listOf(emptySet(),setOf(1),setOf(1),setOf(2,3),emptySet())).validate()}.isFailure)
    }
    @Test fun failedPrerequisiteNeverExecutesDeploymentAndSuccessfulDagRunsExactlyOnce()=runBlocking {
        val ran=mutableListOf<DeployStage>();val states=mutableMapOf<DeployStage,String>()
        assertTrue(runCatching{
            runDeploymentDag(pipeline,{stage,state->states[stage]=state}){stage->
                ran+=stage;if(stage==DeployStage.TEST)error("Actual failing check fixture")
            }
        }.isFailure)
        assertEquals(listOf(DeployStage.BUILD,DeployStage.TEST),ran)
        assertEquals("Failed / review",states[DeployStage.TEST]);assertNull(states[DeployStage.DEPLOY])
        ran.clear();states.clear()
        runDeploymentDag(pipeline,{stage,state->states[stage]=state}){stage->ran+=stage}
        assertEquals(DeployStage.entries.toList(),ran)
        assertTrue(states.values.all{it=="Passed"})
    }
}
