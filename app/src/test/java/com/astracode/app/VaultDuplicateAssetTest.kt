package com.astracode.app

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class VaultDuplicateAssetTest{
    @Test fun streamingTextAndBinaryExactMatchesExcludeProtectedAndRedirectedFiles(){
        val root=Files.createTempDirectory("duplicate-private").toFile().canonicalFile
        val outside=Files.createTempDirectory("duplicate-outside").toFile().canonicalFile
        try{
            val data=byteArrayOf(137.toByte(),80,78,71,13,10,26,10)+ByteArray(180001){(it%251).toByte()}
            val first=File(root,"a.png").apply{writeBytes(data)}
            File(root,"b.png").writeBytes(data)
            File(root,"different.png").writeBytes(data.copyOf().also{it[it.lastIndex]=0})
            File(root,"not-image.png").writeText("not an image")
            File(root,"not-image2.png").writeText("not an image")
            File(root,"a.kt").writeText("fun fixture() = 1")
            File(root,"b.kt").writeText("fun fixture() = 1")
            File(root,".private").apply{mkdir();File(this,"hidden.png").writeBytes(data)}
            File(root,"cache").apply{mkdir();File(this,"cached.png").writeBytes(data)}
            File(root,"signing").apply{mkdir();File(this,"signing.png").writeBytes(data)}
            File(root,"secret.png").writeBytes(data)
            val external=File(outside,"external.png").apply{writeBytes(data)}
            Files.createSymbolicLink(File(root,"link.png").toPath(),external.toPath())
            val before=first.readBytes()
            val report=scanVaultDuplicateAssets(root)
            assertEquals(2,report.groups.size)
            assertEquals(setOf(listOf("a.png","b.png"),listOf("a.kt","b.kt")),report.groups.map{it.paths}.toSet())
            assertArrayEquals(before,first.readBytes())
            assertTrue(external.isFile)
        }finally{root.deleteRecursively();outside.deleteRecursively()}
    }
}
