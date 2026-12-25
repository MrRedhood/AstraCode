package com.astracode.app.storage

import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.filesystem.WorkspaceStorageType
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WorkspaceArchiveTest {
    private fun zipOf(vararg entries:Pair<String,String>):ByteArray {
        val output=ByteArrayOutputStream()
        ZipOutputStream(output).use{zip->entries.forEach{(name,text)->
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }}
        return output.toByteArray()
    }

    private fun stagingPaths(storage:WorkspaceStorage)=storage.listDirectory()
        .filter{it.name.startsWith(".astracode-extract-")}.map{it.path}

    @Test fun rejectedEntryNeverDeletesConcurrentDestinationOrItsChangedFile(){
        val root=Files.createTempDirectory("archive-concurrent-reject")
        try{
            FileManagementSystem(root).use{storage->
                val archive=zipOf("mine.txt" to "archive bytes","excluded.txt" to "reject")
                var injected=false
                try{
                    WorkspaceArchive.extractZipBytes(storage,archive,"restored",entryAllowed={relative->
                        if(relative=="excluded.txt"){
                            // The first archive member was already written. Simulate
                            // an outside writer owning the public destination and
                            // even the exact filename the archive would contain.
                            if(!storage.exists("restored"))storage.createDirectory("restored")
                            storage.writeText("restored/mine.txt","foreign replacement")
                            storage.writeText("restored/unrelated.txt","foreign data")
                            injected=true
                            false
                        }else true
                    })
                    fail("Rejected content must stop extraction.")
                }catch(expected:SecurityException){
                    assertTrue(expected.message.orEmpty().contains("excluded"))
                }
                assertTrue("The competing write actually happened",injected)
                assertEquals("foreign replacement",storage.readTextFresh("restored/mine.txt").text)
                assertEquals("foreign data",storage.readTextFresh("restored/unrelated.txt").text)
                assertFalse(storage.exists("restored/excluded.txt"))
                assertTrue("The unchanged owned stage is removed",stagingPaths(storage).isEmpty())
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun completedStageRefusesConcurrentPublicDestinationWithoutWritingIntoIt(){
        val root=Files.createTempDirectory("archive-concurrent-publication")
        try{
            FileManagementSystem(root).use{storage->
                val archive=zipOf("first.txt" to "one","second.txt" to "two")
                var injected=false
                try{
                    WorkspaceArchive.extractZipBytes(storage,archive,"restored",entryAllowed={relative->
                        if(relative=="second.txt"){
                            if(!storage.exists("restored"))storage.createDirectory("restored")
                            storage.writeText("restored/keep.txt","outside writer")
                            injected=true
                        }
                        true
                    })
                    fail("An existing destination must not be published over.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("already exists",ignoreCase=true))
                }
                assertTrue(injected)
                assertEquals(listOf("keep.txt"),storage.listDirectory("restored").map{it.name})
                assertEquals("outside writer",storage.readTextFresh("restored/keep.txt").text)
                assertTrue(stagingPaths(storage).isEmpty())
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun changedStagedBytesAndUnownedSymlinkArePreservedOnFailure(){
        val root=Files.createTempDirectory("archive-owned-cleanup")
        val outside=Files.createTempFile("archive-unrelated","txt")
        Files.write(outside,"outside original".toByteArray())
        try{
            FileManagementSystem(root).use{real->
                var stage:String?=null
                val wrapped=object:WorkspaceStorage by real{
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry {
                        val moved=real.move(sourcePath,targetPath,replaceExisting)
                        if(targetPath.startsWith(".astracode-extract-")&&targetPath.endsWith("/mine.txt")){
                            stage=targetPath.substringBeforeLast('/')
                            // Same size and timestamp defeats metadata-only ownership.
                            val target=root.resolve(targetPath)
                            val time=Files.getLastModifiedTime(target)
                            Files.write(target,"changed".toByteArray()) 
                            Files.setLastModifiedTime(target,time)
                            real.writeText("$stage/foreign.txt","unowned")
                            Files.createSymbolicLink(root.resolve("$stage/outside-link"),outside)
                        }
                        return moved
                    }
                }
                try{
                    WorkspaceArchive.extractZipBytes(wrapped,zipOf("mine.txt" to "initial","excluded.txt" to "reject"),
                        "restored",entryAllowed={it!="excluded.txt"})
                    fail("Rejected content must stop extraction.")
                }catch(expected:SecurityException){
                    assertTrue(expected.message.orEmpty().contains("staging data was preserved"))
                }
                val retained=requireNotNull(stage)
                assertEquals("changed",real.readTextFresh("$retained/mine.txt").text)
                assertEquals("unowned",real.readTextFresh("$retained/foreign.txt").text)
                assertTrue(Files.isSymbolicLink(root.resolve("$retained/outside-link")))
                assertEquals("outside original",String(Files.readAllBytes(outside)))
                assertFalse(real.exists("restored"))
            }
        }finally{root.toFile().deleteRecursively();Files.deleteIfExists(outside)}
    }

    @Test fun stagedFileCollisionNeverOverwritesTheCompetingBytes(){
        val root=Files.createTempDirectory("archive-stage-collision")
        try{
            FileManagementSystem(root).use{real->
                var foreignPath:String?=null
                val wrapped=object:WorkspaceStorage by real{
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        if(targetPath.startsWith(".astracode-extract-")&&targetPath.endsWith("/mine.txt")){
                            // Insert the target after the caller's final exists
                            // check, immediately before the no-replace move.
                            foreignPath=targetPath
                            real.writeText(targetPath,"not the archive")
                        }
                        return real.move(sourcePath,targetPath,replaceExisting)
                    }
                }
                try{
                    WorkspaceArchive.extractZipBytes(wrapped,zipOf("mine.txt" to "archive"),"restored")
                    fail("An extraction must not replace a staged competing file.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("already exists"))
                    assertTrue(expected.message.orEmpty().contains("staging data was preserved"))
                }
                val foreign=requireNotNull(foreignPath)
                assertEquals("not the archive",real.readTextFresh(foreign).text)
                assertEquals(listOf("mine.txt"),real.listDirectory(foreign.substringBeforeLast('/')).map{it.name})
                assertFalse(real.exists("restored"))
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun sameTimestampChangedStagedBytesFailFinalVerificationBeforePublication(){
        val root=Files.createTempDirectory("archive-stage-verification")
        try{
            FileManagementSystem(root).use{real->
                var changedPath:String?=null
                val wrapped=object:WorkspaceStorage by real{
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry {
                        val result=real.move(sourcePath,targetPath,replaceExisting)
                        if(targetPath.startsWith(".astracode-extract-")&&targetPath.endsWith("/file.txt")){
                            changedPath=targetPath
                            val target=root.resolve(targetPath)
                            val time=Files.getLastModifiedTime(target)
                            Files.write(target,"changed".toByteArray())
                            Files.setLastModifiedTime(target,time)
                        }
                        return result
                    }
                }
                try{
                    WorkspaceArchive.extractZipBytes(wrapped,zipOf("file.txt" to "initial"),"restored")
                    fail("Changed stage bytes must not be published.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("bytes changed before verification"))
                    assertTrue(expected.message.orEmpty().contains("staging data was preserved"))
                }
                assertFalse(real.exists("restored"))
                assertEquals("changed",real.readTextFresh(requireNotNull(changedPath)).text)
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun unsupportedDocumentProviderPublicationFailsClosedAndRetainsItsStage(){
        val root=Files.createTempDirectory("archive-provider-publish")
        try{
            FileManagementSystem(root).use{real->
                val wrapped=object:WorkspaceStorage by real{
                    override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        if(targetPath=="restored")throw IOException("Provider directory rename unsupported")
                        return real.move(sourcePath,targetPath,replaceExisting)
                    }
                }
                real.writeText("untouched.txt","keep")
                try{
                    WorkspaceArchive.extractZipBytes(wrapped,zipOf("file.txt" to "data"),"restored")
                    fail("An unsupported provider must not fall back to direct destructive extraction.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("private project instead"))
                }
                assertFalse(real.exists("restored"))
                assertEquals("keep",real.readTextFresh("untouched.txt").text)
                val retained=stagingPaths(real).single()
                assertEquals("data",real.readTextFresh("$retained/file.txt").text)
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun providerFailureAfterPublicationNeverDeletesVisibleDestination(){
        val root=Files.createTempDirectory("archive-uncertain-publish")
        try{
            FileManagementSystem(root).use{real->
                val wrapped=object:WorkspaceStorage by real{
                    override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        val result=real.move(sourcePath,targetPath,replaceExisting)
                        if(targetPath=="restored"){
                            real.writeText("restored/outside.txt","foreign addition")
                            throw IOException("Provider reported an error after moving the folder")
                        }
                        return result
                    }
                }
                try{
                    WorkspaceArchive.extractZipBytes(wrapped,zipOf("file.txt" to "archive data"),"restored")
                    fail("An uncertain provider result must not be reported as successful.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("destination was not deleted"))
                }
                assertEquals("archive data",real.readTextFresh("restored/file.txt").text)
                assertEquals("foreign addition",real.readTextFresh("restored/outside.txt").text)
                assertTrue(stagingPaths(real).isEmpty())
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun directoryPayloadCannotBypassExpandedLimitAndPublishEmptyFolder(){
        val root=Files.createTempDirectory("archive-directory-payload")
        try{
            FileManagementSystem(root).use{storage->
                // ZipOutputStream permits data in a slash-terminated entry; the
                // reader reports isDirectory=true even though it has a payload.
                val archive=zipOf("folder/" to "x".repeat(32768))
                java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(archive)).use{zip->
                    assertTrue(zip.nextEntry.isDirectory)
                    assertEquals('x'.code,zip.read())
                }
                try{
                    WorkspaceArchive.extractZipBytes(storage,archive,"restored",maxExtractedBytes=1)
                    fail("A data-bearing ZIP directory must not bypass the expanded limit.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("directory contains file data"))
                }
                assertFalse(storage.exists("restored"))
                assertTrue(stagingPaths(storage).isEmpty())
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun normalEmptyDirectoriesStillExtractWithNoExpandedBytes(){
        val root=Files.createTempDirectory("archive-empty-directory")
        try{
            FileManagementSystem(root).use{storage->
                assertTrue(WorkspaceArchive.extractZipBytes(
                    storage,zipOf("folder/" to "", "folder/empty/" to ""),
                    "restored",maxExtractedBytes=0,
                ).isEmpty())
                assertEquals(listOf("empty"),storage.listDirectory("restored/folder").map{it.name})
                assertTrue(storage.listDirectory("restored/folder/empty").isEmpty())
                assertTrue(stagingPaths(storage).isEmpty())
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun successfulExtractionPublishesVerifiedFinalPathsAndNoStageRemains(){
        val root=Files.createTempDirectory("archive-verified-publish")
        try{
            FileManagementSystem(root).use{storage->
                val files=WorkspaceArchive.extractZipBytes(storage,zipOf("nested/A.kt" to "val a=1","empty.txt" to ""),"restored")
                assertEquals(listOf("restored/nested/A.kt","restored/empty.txt"),files)
                assertEquals("val a=1",storage.readTextFresh(files[0]).text)
                assertEquals(0,storage.readBytes(files[1]).size)
                assertTrue(stagingPaths(storage).isEmpty())
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test
    fun zipRoundTripPreservesBytesAndUsesCurrentFolderRelativePaths() {
        val root = Files.createTempDirectory("astracode-workspace-archive").toFile()
        val storage = FileManagementSystem(root.toPath())
        try {
            storage.createDirectory("project")
            storage.createDirectory("project/src")
            val binaryBytes = byteArrayOf(0, 1, -1, -128, 12, 42)
            storage.writeBytes("project/plan.docx", binaryBytes)
            storage.writeText("project/src/Main.kt", "fun main() = Unit\n")

            WorkspaceArchive.createZip(
                storage,
                listOf("project/plan.docx", "project/src"),
                "project/release.zip",
                "project",
            )
            assertTrue(storage.exists("project/release.zip"))

            WorkspaceArchive.extractZip(storage, "project/release.zip", "project/restored")
            assertArrayEquals(binaryBytes, storage.readBytes("project/restored/plan.docx"))
            assertEquals("fun main() = Unit\n", storage.readText("project/restored/src/Main.kt").text)
            assertFalse(storage.exists("project/restored/project"))
        } finally {
            storage.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun moveToZipRemovesSelectedSourcesAfterWritingAndPreservesArchiveBytes() {
        val root = Files.createTempDirectory("astracode-workspace-move-to-zip").toFile()
        val storage = FileManagementSystem(root.toPath())
        try {
            storage.createDirectory("project/src")
            val binaryBytes = byteArrayOf(0, 1, -1, -128, 12, 42)
            storage.writeBytes("project/plan.docx", binaryBytes)
            storage.writeText("project/src/Main.kt", "fun main() = Unit\\n")

            WorkspaceArchive.moveToZip(
                storage,
                listOf("project/plan.docx", "project/src"),
                "project/release.zip",
                "project",
            )

            assertTrue(storage.exists("project/release.zip"))
            assertFalse(storage.exists("project/plan.docx"))
            assertFalse(storage.exists("project/src"))
            WorkspaceArchive.extractZip(storage, "project/release.zip", "project/restored")
            assertArrayEquals(binaryBytes, storage.readBytes("project/restored/plan.docx"))
            assertEquals("fun main() = Unit\\n", storage.readText("project/restored/src/Main.kt").text)
        } finally {
            storage.close()
            root.deleteRecursively()
        }
    }

    @Test fun moveToZipRetainsOriginalsWhenPublishedBytesAreChangedAtSameLength(){
        val root=Files.createTempDirectory("archive-corrupt-publication")
        try{
            FileManagementSystem(root).use{real->
                val original=byteArrayOf(0, 1, -1, 42)
                real.writeBytes("project/src/data.bin",original)
                var corrupted=false
                val wrapped=object:WorkspaceStorage by real{
                    override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        val result=real.move(sourcePath,targetPath,replaceExisting)
                        if(targetPath=="project/release.zip"){
                            val bytes=real.readBytes(targetPath)
                            bytes[0]=(bytes[0].toInt() xor 1).toByte()
                            real.writeBytes(targetPath,bytes)
                            corrupted=true
                        }
                        return result
                    }
                }
                try{
                    WorkspaceArchive.moveToZip(wrapped,listOf("project/src"),"project/release.zip","project")
                    fail("An unverified archive must not trigger deletion of originals.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("Original items were retained"))
                    assertTrue(expected.cause?.message.orEmpty().contains("ZIP bytes did not match"))
                }
                assertTrue(corrupted)
                assertArrayEquals(original,real.readBytes("project/src/data.bin"))
                assertTrue("Uncertain visible destination is preserved",real.exists("project/release.zip"))
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun failedZipMovePreservesChangedStagingFileAndOriginal(){
        val root=Files.createTempDirectory("archive-changed-stage")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("source.txt","original bytes")
                var stagePath:String?=null
                val wrapped=object:WorkspaceStorage by real{
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        stagePath=sourcePath
                        val bytes=real.readBytes(sourcePath)
                        bytes[0]=(bytes[0].toInt() xor 1).toByte()
                        real.writeBytes(sourcePath,bytes)
                        throw IOException("Injected failed publication")
                    }
                }
                try{
                    WorkspaceArchive.moveToZip(wrapped,listOf("source.txt"),"release.zip")
                    fail("Changed staging bytes must not be deleted or reported published.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("staging data may remain"))
                }
                val retained=requireNotNull(stagePath)
                assertTrue(real.exists(retained))
                assertEquals("original bytes",real.readTextFresh("source.txt").text)
                assertFalse(real.exists("release.zip"))
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun moveToZipRetainsOriginalWhenProviderMovesToDifferentFilename(){
        val root=Files.createTempDirectory("archive-wrong-publication")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("source.txt","original bytes")
                val wrapped=object:WorkspaceStorage by real{
                    override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry=
                        real.move(sourcePath,if(targetPath=="release.zip")"release (1).zip" else targetPath,replaceExisting)
                }
                try{
                    WorkspaceArchive.moveToZip(wrapped,listOf("source.txt"),"release.zip")
                    fail("An incorrectly titled destination must not trigger deletion of originals.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("Original items were retained"))
                    assertTrue(expected.cause?.message.orEmpty().contains("exact ZIP destination"))
                }
                assertEquals("original bytes",real.readTextFresh("source.txt").text)
                assertTrue(real.exists("release (1).zip"))
                assertFalse(real.exists("release.zip"))
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test
    fun rejectsZipSlipAndRollsBackTheExtractionFolder() {
        val root = Files.createTempDirectory("astracode-workspace-zip-slip").toFile()
        val storage = FileManagementSystem(root.toPath())
        try {
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("../outside.txt"))
                zip.write("unsafe".toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            storage.writeBytes("malicious.zip", output.toByteArray())

            try {
                WorkspaceArchive.extractZip(storage, "malicious.zip", "restored")
                fail("Unsafe archive path must be rejected.")
            } catch (expected: SecurityException) {
                assertTrue(expected.message.orEmpty().contains("unsafe", ignoreCase = true))
            }
            assertFalse(storage.exists("restored"))
            assertFalse(Files.exists(root.parentFile.toPath().resolve("outside.txt")))
        } finally {
            storage.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsReservedPathsAndExcessivelyLongArchiveNames() {
        val root = Files.createTempDirectory("astracode-archive-path-limits").toFile()
        val storage = FileManagementSystem(root.toPath())
        try {
            storage.writeText("source.txt", "payload")
            try {
                WorkspaceArchive.createZip(storage, listOf("source.txt"), ".astracode-user.zip")
                fail("The user must not write into the reserved recovery namespace.")
            } catch (_: SecurityException) { }
            try {
                WorkspaceArchive.createZip(storage, listOf("source.txt"), ".ASTRACODE-user.zip")
                fail("Case variants of the reserved recovery namespace must also be rejected.")
            } catch (_: SecurityException) { }
            val tooLong = List(60) { "a".repeat(80) }.joinToString("/") + "/out.zip"
            try {
                WorkspaceArchive.createZip(storage, listOf("source.txt"), tooLong)
                fail("Oversized paths must be rejected before writing.")
            } catch (_: SecurityException) { }
            storage.createDirectory("source-dir")
            storage.writeText("source-dir/.ASTRACODE-backup-orphan", "hidden recovery data")
            try {
                WorkspaceArchive.createZip(storage, listOf("source-dir"), "source-dir.zip")
                fail("Internal recovery files inside folders must not be archived.")
            } catch (expected: SecurityException) {
                assertTrue(expected.message.orEmpty().contains("reserved", ignoreCase = true))
            }
            assertFalse(storage.exists("source-dir.zip"))
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("nested/.ASTRACODE-backup-orphan"))
                zip.write("reserved".toByteArray())
                zip.closeEntry()
            }
            storage.writeBytes("reserved.zip", output.toByteArray())
            try {
                WorkspaceArchive.extractZip(storage, "reserved.zip", "restored")
                fail("Reserved system paths inside an archive must be rejected.")
            } catch (_: SecurityException) { }
            assertFalse(storage.exists("restored"))
        } finally {
            storage.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun refusesToOverwriteAnExistingExtractionDestination() {
        val root = Files.createTempDirectory("astracode-workspace-no-overwrite").toFile()
        val storage = FileManagementSystem(root.toPath())
        try {
            storage.writeText("source.txt", "payload")
            WorkspaceArchive.createZip(storage, listOf("source.txt"), "source.zip")
            storage.createDirectory("restored")
            storage.writeText("restored/keep.txt", "keep")

            try {
                WorkspaceArchive.extractZip(storage, "source.zip", "restored")
                fail("Existing destination must not be overwritten.")
            } catch (expected: java.io.IOException) {
                assertTrue(expected.message.orEmpty().contains("already exists", ignoreCase = true))
            }
            assertEquals("keep", storage.readText("restored/keep.txt").text)
        } finally {
            storage.close()
            root.deleteRecursively()
        }
    }
}
