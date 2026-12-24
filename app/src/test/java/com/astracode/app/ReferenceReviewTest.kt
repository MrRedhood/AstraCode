package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ReferenceReviewTest{
    private val path="src/main/kotlin/demo/Example.kt"
    private val source="package demo\nfun work() {\n    val amount = 2 + 3\n    // amount is mentioned here, not a source token\n    println(amount)\n    println(amount + 1)\n}\n"
    @Test fun actualParserTokenPlanChangesOnlySelectedLocalReads(){
        val parsed=LocalStructure.parse(path,source)
        val selected=localRenameTargets(parsed).single()
        assertEquals("amount",selected.name);assertEquals(3,selected.line);assertEquals(9,selected.column)
        val plan=planCheckedLocalRename(path,source,selected,"total")
        assertEquals(contentId(source.toByteArray()),plan.sourceDigest)
        assertEquals(listOf(3,5,6),plan.occurrences.map{it.line})
        assertEquals(listOf(true,false,false),plan.occurrences.map{it.declaration})
        assertTrue(plan.occurrences.all{source.substring(it.start,it.end)=="amount"})
        assertEquals(source.replace("val amount","val total").replace("println(amount","println(total"),plan.edit.after)
        assertTrue(plan.edit.after!!.contains("// amount is mentioned here"))
        assertTrue(LocalStructure.parse(path,plan.edit.after!!).valid)
        val newer=source.replace("    // amount","    // changed amount")
        val newPlan=planCheckedLocalRename(path,newer,selected,"total")
        assertNotEquals(plan,newPlan)
    }
    @Test fun refusesAmbiguousCallableTypeNestedShadowedOrStaleSelections(){
        fun deny(body:String,newName:String="total",params:String=""){
            val text="package demo\nfun work("+params+") {\n    val amount = 2 + 3\n"+body+"\n}\n"
            assertTrue(body+" must be refused",runCatching{
                val target=localRenameTargets(LocalStructure.parse(path,text)).single{it.name=="amount"}
                planCheckedLocalRename(path,text,target,newName)
            }.isFailure)
        }
        deny("    val total = 1\n    println(amount)")
        deny("    println(amount)","total","total: Int")
        deny("    println(amount)","total","amount: Int")
        deny("    val next = { println(amount) }")
        deny("    println(other.amount)")
        deny("    println(amount = 3)")
        deny("    println(amount())")
        deny("    val x: amount = 1")
        deny("    println(\"amount = \u0024amount\")")
        deny("    println(amount)","when")
        deny("    println(amount)","_")
        deny("    val next = amount::class")
        deny("    val next = amount as Number")
        val target=localRenameTargets(LocalStructure.parse(path,source)).single()
        assertTrue(runCatching{planCheckedLocalRename(path,"\n"+source,target,"total")}.isFailure)
        assertTrue(runCatching{planCheckedLocalRename(path,source.replace("2 + 3","someCall()"),target,"total")}.isFailure)
        assertTrue(runCatching{planCheckedLocalRename(path,source.replace("2 + 3","amount"),target,"total")}.isFailure)
        assertTrue(runCatching{planCheckedLocalRename("../Outside.kt",source,target,"total")}.isFailure)
    }
    @Test fun exactSameLanguageCoverageIncludesTokensOnDeclarationLineAndReportsUnindexedFiles()=runBlocking{
        val root=Files.createTempDirectory("scoped-reference-test")
        try{
            FileManagementSystem(root).use{storage->
                val definition="package demo\nclass Target { fun copy(input: Target): Target = input }\n"
                val use="package demo\nfun use(input: Target) = input\n"
                storage.writeText("Target.kt",definition)
                storage.writeText("Use.kt",use)
                storage.writeText("Other.java","package demo;\nclass Other { Target field; }\n")
                storage.writeText("extra.js","const other = Target;\n")
                val index=buildLargeScopedIndex(storage)
                val symbol=index.search("demo.Target").displayed.single{it.kind=="type"}
                val report=index.references(storage,symbol,sameLanguageOnly=true)
                assertTrue(report.sameLanguageOnly);assertEquals(2,report.excludedLanguageFiles)
                assertTrue(report.hits.all{it.path.endsWith(".kt")})
                assertEquals(3,report.hits.count{it.path=="Target.kt"&&it.line==2})
                assertTrue(report.hits.any{it.path=="Use.kt"})
                assertTrue(index.references(storage,symbol).hits.any{it.path=="Other.java"})
                val compact=ScopedProjectSymbolIndex(mapOf("Target.kt" to definition))
                val compactSymbol=compact.symbols.single{it.kind=="type"}
                assertEquals(3,compact.references(compactSymbol).hits.count{it.line==2})
                storage.writeText("Late.kt","package demo\nfun late(input: Target) = input\n")
                val stale=index.references(storage,symbol,sameLanguageOnly=true)
                assertEquals(1,stale.unindexedEligibleFiles)
                assertTrue(stale.hits.none{it.path=="Late.kt"})
                val hit=report.hits.single{it.path=="Use.kt"}
                val receipt=inspectScopedSource(storage,hit.path,index.expectedDigest(hit.path)!!,symbol.name,hit.line,hit.column,hit.confidence)
                assertTrue(receipt.excerpt.contains("▶ 2:"))
                assertTrue(scopeReceiptCurrent(storage,receipt))
                storage.writeText("Use.kt",use.replace("Target","Others"))
                assertFalse(scopeReceiptCurrent(storage,receipt))
            }
        }finally{root.toFile().deleteRecursively()}
    }
    @Test fun exactSourceReceiptRejectsCommentStringAndWrongColumn(){
        val root=Files.createTempDirectory("scoped-reference-token")
        try{
            FileManagementSystem(root).use{storage->
                val text="package demo\nclass Target\n// Target\nfun use() = \"Target\"\n"
                storage.writeText("Target.kt",text)
                val id=contentId(text.toByteArray())
                assertEquals(2,inspectScopedSource(storage,"Target.kt",id,"Target",2,7,"Indexed declaration").line)
                assertTrue(runCatching{inspectScopedSource(storage,"Target.kt",id,"Target",2,6,"Indexed declaration")}.isFailure)
                assertTrue(runCatching{inspectScopedSource(storage,"Target.kt",id,"Target",3,4,"Candidate")}.isFailure)
                assertTrue(runCatching{inspectScopedSource(storage,"Target.kt",id,"Target",4,14,"Candidate")}.isFailure)
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun scriptMaskPreservesPositionsAndOmitsLiteralCommentCandidates(){
        val py="def Target():\n    return items // Target()\n# Target()\ntext = '''Target()\nTarget()'''\nprint(Target())\n"
        val maskPy=scopedMasked("tool.py",py)
        assertEquals(py.length,maskPy.length)
        assertTrue(maskPy.lines()[1].contains("Target()"))
        assertFalse(maskPy.lines()[2].contains("Target"))
        assertFalse(maskPy.lines()[3].contains("Target"))
        assertFalse(maskPy.lines()[4].contains("Target"))
        assertTrue(maskPy.lines()[5].contains("Target()"))
        val tick=96.toChar()
        val js="function Target() {}\nconst template = "+tick+"Target \u0024{"+tick+"Target"+tick+"}"+tick+";\n"+
            "const rx = /Target[}]/;\n// Target\nTarget();\n"
        val maskJs=scopedMasked("tool.js",js)
        assertEquals(js.length,maskJs.length)
        assertFalse(maskJs.lines()[1].contains("Target"))
        assertFalse(maskJs.lines()[2].contains("Target"))
        assertFalse(maskJs.lines()[3].contains("Target"))
        assertTrue(maskJs.lines()[4].contains("Target()"))
        val kt="class Target\nval x = "+tick+"Target"+tick+"\n// Target\n"
        assertFalse(scopedMasked("Tool.kt",kt).lines()[1].contains("Target"))
    }
}
