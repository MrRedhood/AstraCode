package com.astracode.app
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.*
import org.junit.Test
class SemanticEditorFeaturesTest{
    @Test fun declarationsLocalReferencesRainbowAndInlaysAreSourceBound(){
        val source="fun f() {\n  val amount = 2 + (3*4)\n  println(amount)\n}"
        val receipt=requireNotNull(analyzeEditorSemantics("f.kt",source))
        val declaration=source.indexOf("amount")
        val reference=source.lastIndexOf("amount")
        assertTrue(receipt.semantic.any{it.start==declaration&&it.style.color==SyntaxPalette.Property})
        assertTrue(receipt.semantic.any{it.start==reference&&it.style.color==SyntaxPalette.Property})
        assertTrue(receipt.hints.any{it.offset==declaration+6&&"Numeric" in it.label})
        assertEquals("f",receipt.scopeAt(2)?.name)
        assertTrue(receipt.rainbow.map{it.style.color}.distinct().size>=2)
        assertFalse(receipt.matches("f.kt",source+" "))
        val display=codeFoldingVisualTransformation(emptyList(),emptySet(),sourcePath="f.kt",showLineNumbers=false,
            analysisHighlights=receipt.semantic+receipt.rainbow,inlayHints=receipt.hints).filter(AnnotatedString(source))
        assertTrue("amount : Numeric expression" in display.text.text)
        val hint=receipt.hints.single()
        val insertionAfter=display.offsetMapping.originalToTransformed(hint.offset)
        assertEquals(hint.offset,display.offsetMapping.transformedToOriginal(insertionAfter))
    }
}
