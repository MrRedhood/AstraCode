package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class PocketToolchainsTest{
    private fun archive(path:File,rows:Map<String,String>){
        ZipOutputStream(path.outputStream()).use{zip->rows.forEach{(name,content)->
            zip.putNextEntry(ZipEntry(name));zip.write(content.toByteArray());zip.closeEntry()
        }}
    }
    @Test fun exactGradleArchiveInstallsWithoutOverwritingAndRegistryFindsIt(){
        val root=Files.createTempDirectory("pocket-tools").toFile().canonicalFile
        try{
            val zip=File(root,"source.zip")
            archive(zip,mapOf("gradle-8.2/bin/gradle" to "#!/bin/sh\nprintf 'Gradle 8.2\\n'","gradle-8.2/lib/example.jar" to "fixture"))
            val digest=zip.inputStream().use{cacheDigest(it)}
            val installed=installPocketGradleArchive(root,zip,"8.2",digest)
            assertTrue(File(installed.home,"bin/gradle").isFile)
            assertEquals("8.2",pocketGradleDistributions(root).single().version)
            assertTrue(File(root,".astra-gradle/archives/$digest.zip").isFile)
            assertTrue(runCatching{installPocketGradleArchive(root,zip,"8.2",digest)}.isFailure)
            assertTrue(runCatching{installPocketGradleArchive(root,zip,"8.3","a".repeat(64))}.isFailure)
        }finally{root.deleteRecursively()}
    }
    @Test fun zipRejectsTraversalAndWrongPrefix(){
        val root=Files.createTempDirectory("pocket-tool-malicious").toFile().canonicalFile
        try{
            val zip=File(root,"source.zip")
            val stage=File(root,"stage").apply{mkdir()}
            archive(zip,mapOf("gradle-8.2/../../escape" to "oops"))
            val digest=zip.inputStream().use{cacheDigest(it)}
            assertTrue(runCatching{extractPocketToolArchive(zip,stage,digest,"gradle-8.2","bin/gradle")}.isFailure)
            assertFalse(File(root,"escape").exists())
        }finally{root.deleteRecursively()}
    }
    @Test fun sdkCatalogMatchesPinnedComponentsAndCompilerProbeStaysLocal(){
        assertEquals(listOf("platforms/android-36","build-tools/36.0.0"),pocketSdkComponents.map{it.destination})
        assertTrue(pocketSdkComponents.all{it.sha.matches(Regex("[a-f0-9]{64}"))})
        val script=pocketToolchainProbe()
        assertTrue(script.contains("kotlinc"))
        assertTrue(script.contains("rustc"))
        assertTrue(script.contains("go"))
        assertFalse(script.contains("pkg install"))
        assertFalse(script.contains("curl"))
    }
}
