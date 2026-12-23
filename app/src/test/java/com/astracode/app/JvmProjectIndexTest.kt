package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class JvmProjectIndexTest {
    private val source="app/src/main/java/sample/Api.kt"
    private val files=mapOf(
        source to """package sample
// class Imaginary
private class Hidden
internal class InternalApi
class PublicApi {
    class Nested
    val text="class StringMarker"
}
/* class CommentMarker */
fun publicFunction() = Unit
""",
        "app/src/main/java/sample/PackageType.java" to "package sample;\nclass PackageType {}",
        "app/src/main/java/other/Other.kt" to "package other\nclass PublicApi",
        "app/src/main/java/sample/Consumer.kt" to """package sample
fun use()=PublicApi()
""",
        "app/src/main/java/outside/Imported.kt" to """package outside
import sample.PublicApi as AliasApi
fun use()=AliasApi()
// AliasApi
val text="AliasApi"
""",
        "other/src/main/java/sample/Cross.kt" to "package sample\nfun example()=Unit"
    )
    @Test fun boundedSavedTopLevelSymbolsRespectPackageImportAliasAndVisibility() {
        val index=JvmProjectIndex(files)
        assertTrue(index.symbols.any{it.qualified=="sample.PublicApi"})
        assertFalse(index.symbols.any{it.name in setOf("Hidden","Imaginary","Nested","StringMarker","CommentMarker")})
        val same="app/src/main/java/sample/Consumer.kt"
        assertEquals(listOf("PublicApi"),index.completions(same,"package sample\n","PublicA"))
        assertEquals(listOf("InternalApi"),index.completions(same,"package sample\n","Internal"))
        assertTrue(index.completions("other/src/main/java/sample/Cross.kt","package sample\n","Internal").isEmpty())
        assertTrue(index.completions("app/Else.kt","package outside\nimport sample.PackageType\n","Pack").isEmpty())
        assertEquals(listOf("AliasApi"),index.completions("app/Else.kt","package outside\nimport sample.PublicApi as AliasApi\n","Alias"))
        assertTrue(index.completions("app/Else.kt","package outside\nimport sample.*\nimport other.*\n","PublicA").isEmpty())
        assertEquals(listOf("PublicApi"),index.completions("app/Else.kt","package outside\nimport sample.*\n","PublicA"))
    }
    @Test fun uniqueImportNavigationAndLexicalCandidatesDoNotGuessDuplicateDeclarations() {
        val index=JvmProjectIndex(files)
        val symbol=index.symbols.single { it.qualified=="sample.PublicApi" }
        val hits=index.references(symbol,files)
        assertFalse(hits.ambiguous)
        assertTrue(hits.hits.any { it.path.endsWith("Imported.kt") && it.line==2 && it.label=="Resolved import target" })
        assertTrue(hits.hits.any { it.path.endsWith("Imported.kt") && it.line==3 && it.label.endsWith("candidate") })
        assertFalse(hits.hits.any{it.path.endsWith("Imported.kt") && it.line>=4})
        assertTrue(hits.hits.any { it.path.endsWith("Consumer.kt") && it.line==2 })
        val duplicate=files+("app/src/debug/java/sample/Api.kt" to "package sample\nclass PublicApi")
        val duplicateIndex=JvmProjectIndex(duplicate)
        val selected=duplicateIndex.symbols.first{it.qualified=="sample.PublicApi"}
        val ambiguous=duplicateIndex.references(selected,duplicate)
        assertTrue(ambiguous.ambiguous)
        assertEquals(1,ambiguous.hits.size)
    }
    @Test fun completionReceiptRefusesOtherWorkspacePathSourceOrCaret() {
        val receipt=ProjectCompletionReceipt("A.kt","Pub",3,listOf("PublicApi"))
        assertTrue(receipt.matches("A.kt","Pub",3))
        assertFalse(receipt.matches("B.kt","Pub",3))
        assertFalse(receipt.matches("A.kt","Pug",3))
        assertFalse(receipt.matches("A.kt","Pub",2))
    }
}
