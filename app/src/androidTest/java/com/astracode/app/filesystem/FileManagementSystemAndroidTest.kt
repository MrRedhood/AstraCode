package com.astracode.app.filesystem

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.filesystem.FileManagementSystem
import java.nio.file.Files
import java.util.Comparator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FileManagementSystemAndroidTest {
    @Test
    fun workspaceCanReadAndAtomicallySaveRepairedUtf8OnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = Files.createTempDirectory(context.cacheDir.toPath(), "astracode-filesystem-")
        try {
            val malformedBytes = byteArrayOf(
                'a'.code.toByte(),
                0xE2.toByte(),
                0x82.toByte(),
                'b'.code.toByte(),
            )
            Files.write(workspace.resolve("sample.txt"), malformedBytes)

            FileManagementSystem(workspace).use { fileSystem ->
                val snapshot = fileSystem.readText("sample.txt", readBufferSize = 1)
                assertEquals("a\uFFFD" + "b", snapshot.text)
                assertTrue(snapshot.wasRepaired)

                fileSystem.writeText("sample.txt", snapshot.text)
                assertArrayEquals(
                    byteArrayOf('a'.code.toByte(), 0xEF.toByte(), 0xBF.toByte(), 0xBD.toByte(), 'b'.code.toByte()),
                    Files.readAllBytes(workspace.resolve("sample.txt")),
                )
            }
        } finally {
            Files.walk(workspace).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }
    @Test
    fun replacedPrivateWorkspaceRootNeverPublishesIntoAnotherDirectory() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val fixture=Files.createTempDirectory(context.cacheDir.toPath(),"astracode-root-guard-")
        val root=Files.createDirectory(fixture.resolve("project"))
        val retained=fixture.resolve("retained")
        val outside=Files.createDirectory(fixture.resolve("other"))
        Files.write(root.resolve("original.txt"),"original".toByteArray())
        Files.write(outside.resolve("sentinel.txt"),"unrelated".toByteArray())
        try {
            FileManagementSystem(root).use{storage->
                assertEquals("original",storage.readTextFresh("original.txt").text)
                Files.move(root,retained)
                org.junit.Assume.assumeTrue("Symbolic links must be supported for this fixture",
                    runCatching{Files.createSymbolicLink(root,outside)}.isSuccess)
                assertTrue(runCatching{storage.writeText("different.txt","must not publish")}.exceptionOrNull() is SecurityException)
                assertTrue(runCatching{storage.writeBytes("different.bin",byteArrayOf(1,2))}.exceptionOrNull() is SecurityException)
                assertTrue(runCatching{storage.createDirectory("different-folder/deep")}.exceptionOrNull() is SecurityException)
                assertEquals(listOf("sentinel.txt"),Files.newDirectoryStream(outside).use{dir->dir.map{it.fileName.toString()}.sorted()})
                assertEquals("unrelated",String(Files.readAllBytes(outside.resolve("sentinel.txt")),Charsets.UTF_8))
                assertEquals("original",String(Files.readAllBytes(retained.resolve("original.txt")),Charsets.UTF_8))
                Files.delete(root)
                Files.move(retained,root)
                storage.writeText("different.txt","inside original")
                assertEquals("inside original",storage.readTextFresh("different.txt").text)
            }
        }finally{
            // Files.walk does not follow symlinks; remove only the disposable fixture.
            Files.walk(fixture).use{paths->paths.sorted(Comparator.reverseOrder()).forEach{Files.deleteIfExists(it)}}
        }
    }
    @Test
    fun nativeExactCreateDoesNotOverwriteAndCleansItsVerifiedStageOnDevice() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val workspace=Files.createTempDirectory(context.cacheDir.toPath(),"astracode-create-")
        try{
            FileManagementSystem(workspace).use{storage->
                val created=storage.writeTextIfAbsent("Makefile","all:")
                assertEquals("Makefile",created.path)
                assertTrue(runCatching{storage.writeTextIfAbsent("Makefile","replaced")}
                    .exceptionOrNull() is java.nio.file.FileAlreadyExistsException)
                assertEquals("all:",storage.readTextFresh("Makefile").text)
                assertEquals(listOf("Makefile"),storage.listDirectory().map{it.path})
            }
        }finally{
            Files.walk(workspace).use{paths->paths.sorted(Comparator.reverseOrder()).forEach{Files.deleteIfExists(it)}}
        }
    }
}
