package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VerifiedArtifactCacheTest{
    @Test fun binaryInputsAndToolchainAffectKeyGeneratedOutputsDoNot(){
        val root=Files.createTempDirectory("artifact-input").toFile()
        try{
            File(root,"package-lock.json").writeText("{}")
            File(root,"asset.png").writeBytes(byteArrayOf(1,2,3))
            val before=artifactInputFingerprint(root)
            File(root,"build").mkdir();File(root,"build/output.apk").writeText("generated")
            assertEquals(before,artifactInputFingerprint(root))
            File(root,"asset.png").writeBytes(byteArrayOf(1,2,4))
            val after=artifactInputFingerprint(root);assertNotEquals(before.digest,after.digest)
            val key=artifactCacheKey(after,"build\ntest","version","build/output.apk","abi")
            assertNotEquals(key,artifactCacheKey(after,"build\ntest","new version","build/output.apk","abi"))
            assertTrue(cacheHasRecognizedLock(setOf("package-lock.json")))
            assertFalse(cacheHasRecognizedLock(setOf("package.json")))
        }finally{root.deleteRecursively()}
    }
    @Test fun priorArtifactChecksumVerifiedAndNeverOverwrites(){
        val root=Files.createTempDirectory("artifact-cache").toFile()
        try{
            val project=File(root,"project").apply{mkdir()}
            val cache=File(root,"cache")
            val source=File(root,"output").apply{writeText("actual verified output")}
            val digest=source.inputStream().use{cacheDigest(it)}
            val receipt=VerifiedArtifactCacheReceipt("a".repeat(64),"b".repeat(64),"build/output.bin",digest,source.length(),1)
            saveVerifiedArtifact(cache,source,receipt)
            assertEquals(receipt,VerifiedArtifactCacheReceipt.decode(receipt.encode()))
            val path=restoreVerifiedArtifact(cache,project,receipt)
            assertEquals(source.readText(),File(project,path).readText())
            assertTrue(runCatching{restoreVerifiedArtifact(cache,project,receipt)}.isFailure)
            verifiedCacheArtifact(cache,receipt).writeText("corrupted")
            assertTrue(runCatching{verifiedCacheArtifact(cache,receipt)}.isFailure)
        }finally{root.deleteRecursively()}
    }
}
