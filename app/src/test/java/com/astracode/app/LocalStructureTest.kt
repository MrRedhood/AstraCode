package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class LocalStructureTest {
    @Test fun expressionTreeAndNestedGroupsAreLocalAndBounded() {
        val source="""fun demo() {
            |   val amount = 2 + (3 * 4)
            |   val flag = true
            |   // class False {
            |   val literal = "fun fake() {"
            |   if (flag) { println(amount) }
            |}""".trimMargin()
        val tree=LocalStructure.parse("Demo.kt",source)
        assertTrue(tree.valid)
        assertTrue(tree.search("expr:binary","*").any{it.name=="*"})
        assertEquals("Numeric expression",tree.declarations.single{it.name=="amount"}.typeHint)
        assertEquals("Boolean",tree.declarations.single{it.name=="flag"}.typeHint)
        assertFalse(tree.declarations.any{it.name=="False" || it.name=="fake"})
        assertTrue(LocalStructure.estimatedComplexity(tree).single().second>=2)
        assertFalse(LocalStructure.parse("Bad.kt","fun f(){ val x = (2 }").valid)
        assertTrue(runCatching { LocalStructure.parse("x.kt","(".repeat(80)) }.isFailure)
    }
    @Test fun renameRequiresDirectImmutableUnambiguousReferences() {
        val source="""fun f() {
            |    val total = 2
            |    println(total)
            |}""".trimMargin()
        val result=LocalStructure.renameLocal(LocalStructure.parse("Demo.kt",source),"total","amount")
        assertTrue("val amount" in result);assertTrue("println(amount)" in result)
        listOf(source.replace("println(total)","println(other.total)"),source.replace("println(total)","if (true) { println(total) }"),
            source.replace("println(total)","println(\"total\")")).forEach {
            assertTrue(runCatching{LocalStructure.renameLocal(LocalStructure.parse("Demo.kt",it),"total","amount")}.isFailure)
        }
        assertTrue(runCatching{LocalStructure.renameLocal(LocalStructure.parse("Demo.kt",source),"total","class")}.isFailure)
    }
    @Test fun extractionAndImportOrderingDoNotModifyOtherSource() {
        val source="fun demo(): Int {\n    return 42\n}"
        val result=LocalStructure.extractReturnLiteral(LocalStructure.parse("Demo.kt",source),2,"answer")
        assertEquals("fun demo(): Int {\n    val answer = 42\n    return answer\n}",result)
        val imports="package p\n\nimport z.B\nimport a.A\nimport z.B\n\nclass C"
        assertEquals("package p\n\nimport a.A\nimport z.B\n\nclass C",LocalStructure.organizeImports("Demo.kt",imports))
        assertTrue(runCatching{LocalStructure.organizeImports("demo.js","import x from 'x'")}.isFailure)
    }
    @Test fun duplicateBodiesAndCandidateDeadCodeUseStructure() {
        val source="""fun a() {
            |  val unused = 1
            |  println("identical")
            |  return
            |  val dead = 2
            |}
            |fun b() {
            |  val unused = 1
            |  println("identical")
            |  return
            |  val dead = 2
            |}""".trimMargin()
        val tree=LocalStructure.parse("Demo.kt",source)
        assertTrue(LocalStructure.duplicateBodies(tree).any{it.map{d->d.name}.toSet()==setOf("a","b")})
        val simple="fun f() {\n  return 1\n  val dead = 2\n}"
        assertTrue(LocalStructure.unreachableCandidates(LocalStructure.parse("Demo.kt",simple)).contains(3))
        assertTrue(LocalStructure.localUnusedCandidates(LocalStructure.parse("Demo.kt","fun f(){ val unused = 1 }")).any{it.name=="unused"})
    }
}
