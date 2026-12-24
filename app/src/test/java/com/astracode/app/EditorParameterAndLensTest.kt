package com.astracode.app
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.*
import org.junit.Test
class EditorParameterAndLensTest{
    @Test fun sameFileParameterNamesAndActualDiagnosticLinesBecomeVisualHints(){
        val source="""fun greet(name: String, times: Int) {
            |    println(name)
            |}
            |@Test
            |fun demo() {
            |    greet("Astra", 2)
            |}""".trimMargin()
        val receipt=requireNotNull(analyzeEditorSemantics("Demo.kt",source))
        assertTrue(receipt.hints.any{it.label=="name: "})
        assertTrue(receipt.hints.any{it.label=="times: "})
        val lenses=buildEditorCodeLenses(receipt,listOf(6))
        assertTrue(lenses.any{it.line==5&&it.text.contains("1 diagnostics")&&it.text.contains("test declaration")})
        val output=codeFoldingVisualTransformation(emptyList(),emptySet(),sourcePath="Demo.kt",showLineNumbers=false,
            inlayHints=receipt.hints,codeLenses=lenses).filter(AnnotatedString(source))
        assertTrue(output.text.text.contains("greet(name: \"Astra\", times: 2)"))
        assertTrue(output.text.text.contains("test declaration (not run)"))
    }
}
