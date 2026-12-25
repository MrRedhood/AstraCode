package com.astracode.app

import java.io.File
import java.io.ByteArrayInputStream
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
    @Test fun matchingOuterDigestCannotInstallArchiveWithCorruptStoredMember(){
        val root=Files.createTempDirectory("pocket-tool-crc").toFile().canonicalFile
        try{
            val name="gradle-8.2/bin/gradle"
            val payload="#!/bin/sh\nprintf 'unique gradle launcher fixture'\n".toByteArray()
            val expectedCrc=java.util.zip.CRC32().apply{update(payload)}.value
            val good=File(root,"good.zip")
            ZipOutputStream(good.outputStream()).use{zip->
                zip.putNextEntry(ZipEntry("gradle-8.2/"));zip.closeEntry()
                zip.putNextEntry(ZipEntry(name).apply{
                    method=ZipEntry.STORED
                    size=payload.size.toLong();compressedSize=size;crc=expectedCrc
                })
                zip.write(payload);zip.closeEntry()
                zip.putNextEntry(ZipEntry("gradle-8.2/lib/example.jar"))
                zip.write("fixture".toByteArray());zip.closeEntry()
            }
            val damaged=good.readBytes()
            val at=(0..damaged.size-payload.size).single{offset->payload.indices.all{damaged[offset+it]==payload[it]}}
            damaged[at]=(damaged[at].toInt() xor 1).toByte()
            val bad=File(root,"bad.zip").apply{writeBytes(damaged)}
            val badDigest=bad.inputStream().use{cacheDigest(it)}
            assertNotEquals(good.inputStream().use{cacheDigest(it)},badDigest)
            // Prove the fixture retains the original member size and central
            // CRC but contains different actual bytes, despite its matching SHA.
            java.util.zip.ZipFile(bad).use{zip->
                val entry=zip.getEntry(name)
                assertEquals(payload.size.toLong(),entry.size)
                assertEquals(expectedCrc,entry.crc)
                val actual=damaged.copyOfRange(at,at+payload.size)
                assertNotEquals(expectedCrc,java.util.zip.CRC32().apply{update(actual)}.value)
            }
            val rejected=runCatching{installPocketGradleArchive(root,bad,"8.2",badDigest)}.exceptionOrNull()
            // Either our explicit CRC guard or a ZIP provider that already
            // verifies CRC must reject before cache/distribution promotion.
            assertTrue("Corrupt archive was not rejected: $rejected",
                rejected is java.util.zip.ZipException||
                rejected is IllegalArgumentException&&rejected.message.orEmpty().contains("CRC"))
            assertTrue(pocketGradleDistributions(root).isEmpty())
            assertFalse(File(root,".astra-gradle/archives/$badDigest.zip").exists())
            assertTrue(File(root,".astra-gradle/archives").listFiles().orEmpty().isEmpty())
            assertTrue(File(root,".astra-gradle/distributions").listFiles().orEmpty().isEmpty())
            assertArrayEquals(damaged,bad.readBytes())
            val goodDigest=good.inputStream().use{cacheDigest(it)}
            val installed=installPocketGradleArchive(root,good,"8.2",goodDigest)
            assertArrayEquals(payload,File(installed.home,"bin/gradle").readBytes())
            assertTrue(File(root,".astra-gradle/archives/$goodDigest.zip").isFile)
            assertEquals("8.2",pocketGradleDistributions(root).single().version)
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
    @Test fun archiveExpansionChecksActualDestinationBeforeWriting(){
        val root=Files.createTempDirectory("pocket-tool-space").toFile().canonicalFile
        try{
            val zip=File(root,"source.zip")
            val stage=File(root,"stage").apply{mkdir()}
            val rows=mapOf("gradle-8.2/bin/gradle" to "#!/bin/sh\n","gradle-8.2/lib/example.jar" to "fixture")
            archive(zip,rows)
            val digest=zip.inputStream().use{cacheDigest(it)}
            val declared=rows.values.sumOf{it.toByteArray().size.toLong()}
            val failed=runCatching{extractPocketToolArchive(zip,stage,digest,"gradle-8.2","bin/gradle",usableBytes={volume->
                assertEquals(stage.canonicalFile,volume.canonicalFile)
                toolArchiveSpaceReserve+declared-1
            })}.exceptionOrNull()
            assertTrue(failed is IllegalArgumentException)
            assertTrue(failed?.message.orEmpty().contains("declared archive expansion"))
            assertTrue(stage.listFiles().orEmpty().isEmpty())
            assertEquals(digest,zip.inputStream().use{cacheDigest(it)})
            val extracted=extractPocketToolArchive(zip,stage,digest,"gradle-8.2","bin/gradle",usableBytes={toolArchiveSpaceReserve+declared})
            assertTrue(File(extracted,"bin/gradle").isFile)
        }finally{root.deleteRecursively()}
    }
    @Test fun stagingCopyChecksFreeSpaceAndDoesNotTruncateOtherFiles(){
        val root=Files.createTempDirectory("pocket-copy-space").toFile().canonicalFile
        try{
            val bytes="archive fixture".toByteArray()
            val stage=File.createTempFile("archive-", ".zip",root)
            assertTrue(runCatching{copyPocketToolArchive(ByteArrayInputStream(bytes),stage,usableBytes={volume->
                assertEquals(root,volume.canonicalFile)
                toolArchiveSpaceReserve
            })}.isFailure)
            assertEquals(0L,stage.length())
            assertEquals(bytes.size.toLong(),copyPocketToolArchive(ByteArrayInputStream(bytes),stage,usableBytes={toolArchiveSpaceReserve+bytes.size}))
            assertArrayEquals(bytes,stage.readBytes())
            val other=File(root,"user.txt").apply{writeText("preserve me")}
            assertTrue(runCatching{copyPocketToolArchive(ByteArrayInputStream(bytes),other,usableBytes={Long.MAX_VALUE})}.isFailure)
            assertEquals("preserve me",other.readText())
        }finally{root.deleteRecursively()}
    }

}
