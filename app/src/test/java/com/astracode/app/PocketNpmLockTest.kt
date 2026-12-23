package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class PocketNpmLockTest{
    @Test fun rejectsNonRegistryManifestAndLock(){
        val local="""{"name":"demo","version":"1.0.0","dependencies":{"sample":"file:../private"}}"""
        assertTrue(runCatching{pocketNpmManifest(local)}.isFailure)
        val manifest=pocketNpmManifest("""{"name":"demo","version":"1.0.0","dependencies":{"sample":"^1.0.0"}}""")
        val bad="""{"name":"demo","version":"1.0.0","lockfileVersion":3,"packages":{"":{"name":"demo","version":"1.0.0","dependencies":{"sample":"^1.0.0"}},"node_modules/sample":{"version":"1.0.0","resolved":"https://wrong.example/sample.tgz","integrity":"sha512-AAAAAAAAAAAAAAAAAAAAAAAAAAAA"}}}"""
        assertTrue(runCatching{validatePocketNpmLock(bad,manifest)}.isFailure)
    }
    @Test fun realNpmCacheOnlyLockGeneration(){
        val root=Files.createTempDirectory("pocket-real-lock").toFile().canonicalFile
        try{
            val manifest="""{"name":"demo","version":"1.0.0","private":true}"""
            File(root,"package.json").writeText(manifest)
            val script=pocketNpmLockCommand(root,emptyMap())
            val p=ProcessBuilder("bash","-c",script).directory(root).redirectErrorStream(true).start()
            try{
                assertTrue("npm lock command timed out",p.waitFor(60,TimeUnit.SECONDS))
                val output=p.inputStream.bufferedReader().readText()
                assertEquals(output,0,p.exitValue())
            }finally{if(p.isAlive)p.destroyForcibly()}
            assertTrue(File(root,".astra-npm-user.conf").isFile)
            assertTrue(File(root,".astra-npm-global.conf").isFile)
            assertEquals(0L,File(root,".astra-npm-user.conf").length())
            assertEquals(0L,File(root,".astra-npm-global.conf").length())
            val lock=File(root,"package-lock.json").readText()
            validatePocketNpmLock(lock,pocketNpmManifest(manifest))
            assertEquals(manifest,File(root,"package.json").readText())
            assertEquals(1,pocketLockInventory(mapOf("package-lock.json" to lock,"package.json" to manifest)).size)
        }finally{root.deleteRecursively()}
    }
}
