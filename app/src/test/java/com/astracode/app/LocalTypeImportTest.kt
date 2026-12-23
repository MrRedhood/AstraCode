package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class LocalTypeImportTest{
    @Test fun uniquePublicProjectTypeAddsExactImport(){
        val old="package demo\n\nfun main() { val item = Widget() }"
        val files=mapOf("main.kt" to old,"Widget.kt" to "package other\n\nclass Widget")
        val proposal=proposeLocalTypeImport("main.kt",files,"Widget")
        assertEquals("other.Widget",proposal.target)
        assertTrue("import other.Widget" in proposal.updated)
        assertTrue(proposal.updated.endsWith("fun main() { val item = Widget() }"))
        assertTrue(runCatching{proposeLocalTypeImport("main.kt",files+("Another.kt" to "package elsewhere\nclass Widget"),"Widget")}.isFailure)
        assertTrue(runCatching{proposeLocalTypeImport("main.kt",files+("Widget.kt" to "package other\nprivate class Widget"),"Widget")}.isFailure)
        assertTrue(runCatching{proposeLocalTypeImport("main.kt",files+("main.kt" to "package demo\nimport other.*\nfun f() { Widget() }"),"Widget")}.isFailure)
    }
}
