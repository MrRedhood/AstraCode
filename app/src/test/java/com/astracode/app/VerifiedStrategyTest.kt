package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class VerifiedStrategyTest {
    private val first=AgentRecipe("Reader","Read source","READ Main.kt")
    private val second=AgentRecipe("Verifier","Run check","TERMINAL pwd")
    private val nodes=listOf(FlowNode(first.name,"",emptySet(),false,expectedOutput="main"),
        FlowNode(second.name,"",setOf(1),false,expectedOutput="Exit 0"))
    private val skills=strategySkillsFingerprint(listOf("fixture" to "selected instructions"))
    private val source="a".repeat(64)

    @Test fun strategyRequiresActualAcceptedOutputForEveryStepAndKeepsExactRecipeRevision() {
        val strategy=requireNotNull(createVerifiedStrategy(nodes,listOf(first,second),skills,source,booleanArrayOf(true,true),123))
        assertEquals(strategy,VerifiedStrategy.decode(strategy.encode()))
        assertNull(createVerifiedStrategy(nodes,listOf(first,second),skills,source,booleanArrayOf(true,false),123))
        assertNull(createVerifiedStrategy(nodes.map { it.copy(expectedOutput="") },listOf(first,second),skills,source,booleanArrayOf(true,true),123))
        val draft=strategy.draft(listOf(first,second),skills)
        assertTrue(draft.all { it.confirm })
        assertEquals(setOf(1),draft[1].after)
        assertEquals("Exit 0",draft[1].expectedOutput)
        assertTrue(runCatching { strategy.draft(listOf(first.copy(recipe="READ Other.kt"),second),skills) }.isFailure)
        assertTrue(runCatching { strategy.draft(listOf(first,second),"b".repeat(64)) }.isFailure)
    }
    @Test fun libraryExplicitlyNamesAndPreservesExistingStrategies() {
        val item=requireNotNull(createVerifiedStrategy(nodes,listOf(first,second),skills,source,booleanArrayOf(true,true),123))
        val library=saveNamedStrategy(emptyMap(),"Verified local workflow",item)
        assertEquals(item,VerifiedStrategy.decode(library.values.single()))
        assertTrue(runCatching { saveNamedStrategy(library,"Verified local workflow",item) }.isFailure)
        assertFalse(item.encode().contains("selected instructions"))
    }
}
