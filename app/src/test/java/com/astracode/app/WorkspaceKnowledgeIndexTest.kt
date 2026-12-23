package com.astracode.app
import org.junit.Assert.*
import org.junit.Test

class WorkspaceKnowledgeIndexTest{
    @Test fun persistentMetadataIsBoundedRelevantAndStaleAware(){
        val files=mapOf("app/src/main/java/Invoice.kt" to "package demo\nclass InvoiceService",
            "app/build.gradle.kts" to "dependencies { implementation(\"org.example:invoice-lib:1.0\") }")
        val index=buildWorkspaceKnowledge(files,1)
        assertEquals(index,WorkspaceKnowledgeIndex.decode(index.encode()))
        assertEquals(sourceFingerprint(knowledgeEligible(files)),index.source)
        val relevant=knowledgeRelevant(index,"Invoice service",index.source)
        assertTrue(relevant.contains("InvoiceService"))
        assertTrue(relevant.contains("matches current"))
        assertTrue(knowledgeRelevant(index,"Invoice service","changed").contains("may be stale"))
        assertEquals("",knowledgeRelevant(index,"unrelated topology",index.source))
        assertTrue(index.facts.none{it.value.contains("package demo")})
    }
}
