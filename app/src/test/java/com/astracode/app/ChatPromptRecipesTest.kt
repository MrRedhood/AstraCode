package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ChatPromptRecipesTest {
    @Test fun exactVariablesAreNonRecursiveAndEscapedOpenersRemainLiteral(){
        val template="Review {{target}} twice: {{target}}. Literal \\{{target}}. CSS {{ not_a_token }}."
        assertEquals(listOf("target"),recipeVariables(template))
        val actual=expandChatRecipe(template,mapOf("target" to "Main.kt {{untouched}}"))
        assertEquals("Review Main.kt {{untouched}} twice: Main.kt {{untouched}}. Literal {{target}}. CSS {{ not_a_token }}.",actual)
        assertEquals("plain source { value }",expandChatRecipe("plain source { value }",emptyMap()))
    }

    @Test fun validatesRequiredFieldsExactKeysAndExpansionBoundaries(){
        fun rejected(block:()->Unit){try{block();fail("Expected rejection")}catch(_:IllegalArgumentException){}}
        rejected{expandChatRecipe("{{x}}",emptyMap())}
        rejected{expandChatRecipe("{{x}}",mapOf("x" to "value","y" to "unrequested"))}
        rejected{expandChatRecipe("{{x}}",mapOf("x" to " "))}
        rejected{recipeVariables((1..9).joinToString(" "){ "{{v$it}}" })}
        rejected{expandChatRecipe("{{x}}".repeat(10),mapOf("x" to "v".repeat(2_000)))}
        rejected{validateChatRecipe(" ", "body")}
        rejected{validateChatRecipe("Recipe","body".repeat(1001))}
        assertEquals("ab",boundedRecipeInput("ab😀",3))
        rejected{validateChatRecipe("Recipe","bad \uD83D")}
    }

    @Test fun blocksKnownCredentialTextFromTemplatesAndExpandedValues(){
        val fixture="sk-abcdefghijklmnopqrstuvwxyz123456"
        try{validateChatRecipe("Recipe","Token "+fixture);fail("Expected credential rejection")}
        catch(_:IllegalArgumentException){}
        try{expandChatRecipe("Investigate {{value}}",mapOf("value" to fixture));fail("Expected credential rejection")}
        catch(_:IllegalArgumentException){}
        builtInChatPromptRecipes.forEach{recipe->
            validateChatRecipe(recipe.title,recipe.body)
            assertTrue(recipe.builtIn)
            assertTrue(expandChatRecipe(recipe.body,recipeVariables(recipe.body).associateWith{"fixture"}).isNotBlank())
        }
    }

    @Test fun insertingNeverReplacesOrClipsExistingDraft(){
        assertEquals("A current draft\n\nNew explicit text",appendChatRecipe("A current draft","New explicit text"))
        assertEquals("  \n\nNew explicit text",appendChatRecipe("  ","New explicit text"))
        assertEquals("New explicit text",appendChatRecipe("","New explicit text"))
        assertNull(appendChatRecipe("x".repeat(30_000),"additional"))
        assertNull(appendChatRecipe("Existing"," "))
    }
}
