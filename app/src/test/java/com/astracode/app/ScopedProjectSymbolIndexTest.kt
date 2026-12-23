package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class ScopedProjectSymbolIndexTest{
    @Test fun nestedKotlinOwnersMethodsAndAmbiguousReferenceTokens(){
        val files=mapOf("src/Outer.kt" to """package demo
class Outer {
    class Nested {
        fun execute() {
            val local = 1
        }
    }
}
class Other {
    fun execute() {}
}
""","src/Use.kt" to """package demo
fun use() {
    Nested.execute()
    execute()
    // execute()
    val ignored = "execute()"
}
""")
        val index=ScopedProjectSymbolIndex(files)
        val nested=index.symbols.single{it.qualified=="demo.Outer.Nested.execute"}
        assertTrue(index.symbols.any{it.qualified=="demo.Outer.Nested.execute.local"})
        assertTrue(index.symbols.any{it.qualified=="demo.Other.execute"})
        val references=index.references(nested)
        assertTrue(references.ambiguous)
        assertTrue(references.hits.any{it.path=="src/Use.kt" && it.line==3 && it.confidence.startsWith("Owner-qualified")})
        assertTrue(references.hits.any{it.path=="src/Use.kt" && it.line==4 && it.confidence.contains("Ambiguous")})
        assertFalse(references.hits.any{it.path=="src/Use.kt" && it.line in 5..6})
    }
    @Test fun javaMethodsAndPythonIndentationIndexed(){
        val index=ScopedProjectSymbolIndex(mapOf(
            "src/Service.java" to "package demo;\npublic class Service {\n public int read() { return 1; }\n}\n",
            "server.py" to "class Worker:\n    def run(self):\n        def nested():\n            pass\n    def next(self):\n        pass\n"))
        assertTrue(index.symbols.any{it.qualified=="demo.Service.read"})
        assertTrue(index.symbols.any{it.qualified=="server.Worker.run.nested"})
        assertTrue(index.symbols.any{it.qualified=="server.Worker.next"})
    }
}
