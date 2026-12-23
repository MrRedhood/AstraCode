package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
class LocalDefinitionPeekTest{
    @Test fun localOnlySourceAndBoundedSnippet(){
        val root=Files.createTempDirectory("lsp-peek").toFile()
        val outside=Files.createTempFile("outside",".kt").toFile()
        try{
            val inside=java.io.File(root,"Main.kt")
            inside.writeText("package x\nclass Demo\n")
            val location=resolveDefinitionPeek(root,inside.toURI().toString()+"#2:1")
            assertEquals("Main.kt",location.path)
            assertTrue(createDefinitionPeek(location,inside.readText()).snippet.contains("2 │ class Demo"))
            assertTrue(runCatching{resolveDefinitionPeek(root,outside.toURI().toString()+"#1:1")}.isFailure)
            assertTrue(runCatching{resolveDefinitionPeek(root,"https://example.invalid/x.kt#1:1")}.isFailure)
            assertTrue(runCatching{createDefinitionPeek(location.copy(line=500),inside.readText())}.isFailure)
        }finally{root.deleteRecursively();outside.delete()}
    }
}
