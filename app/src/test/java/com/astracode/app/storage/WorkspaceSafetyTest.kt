package com.astracode.app.storage

import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.filesystem.WorkspaceStorageType
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WorkspaceSafetyTest {
    @Test fun noReplaceVerifiedCopyNeverOverwritesAFileThatAppearsWhileStaging(){
        val root=Files.createTempDirectory("safety-no-replace-stage")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("source.txt","source bytes")
                var injected=false
                val wrapped=object:WorkspaceStorage by real{
                    override fun writeBytes(relativePath:String,bytes:ByteArray){
                        real.writeBytes(relativePath,bytes)
                        if(!injected&&(relativePath.startsWith(".astracode-new-")||relativePath.startsWith(".astracode-tmp-"))){
                            injected=true
                            real.writeText("target.txt","outside writer's bytes")
                        }
                    }
                }
                try{
                    WorkspaceSafety.copyVerified(wrapped,"source.txt","target.txt",replaceExisting=false)
                    fail("A no-replace copy must not displace the competing target.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("Destination appeared during write"))
                }
                assertTrue(injected)
                assertEquals("source bytes",real.readTextFresh("source.txt").text)
                assertEquals("outside writer's bytes",real.readTextFresh("target.txt").text)
                assertTrue(real.listDirectory().none{it.name.startsWith(".astracode-new-")})
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun verifiedNewWriteUsesNoReplaceMoveEvenIfTargetAppearsAtTheCommitGate(){
        val root=Files.createTempDirectory("safety-no-replace-move")
        try{
            FileManagementSystem(root).use{real->
                var injected=false
                val wrapped=object:WorkspaceStorage by real{
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        if(targetPath=="target.txt"){
                            assertFalse("Publication must use no-replace",replaceExisting)
                            injected=true
                            real.writeText(targetPath,"late outside data")
                        }
                        return real.move(sourcePath,targetPath,replaceExisting)
                    }
                }
                try{
                    WorkspaceSafety.writeVerified(wrapped,"target.txt","new bytes".toByteArray(),replaceExisting=false)
                    fail("A no-replace move must refuse the competing target.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("already exists"))
                }
                assertTrue(injected)
                assertEquals("late outside data",real.readTextFresh("target.txt").text)
                assertTrue(real.listDirectory().none{it.name.startsWith(".astracode-new-")})
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun explicitRegularFileOverwriteRefusesAnOutsideDirectoryReplacementDuringStaging(){
        val root=Files.createTempDirectory("safety-replace-directory")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("target.txt","old")
                var injected=false
                val wrapped=object:WorkspaceStorage by real{
                    override fun writeBytes(relativePath:String,bytes:ByteArray){
                        real.writeBytes(relativePath,bytes)
                        if(!injected&&relativePath.startsWith(".astracode-tmp-")){
                            injected=true
                            real.delete("target.txt",recursive=false)
                            real.createDirectory("target.txt")
                            real.writeText("target.txt/keep.txt","outside directory bytes")
                        }
                    }
                }
                try{
                    WorkspaceSafety.writeVerified(wrapped,"target.txt","new".toByteArray(),replaceExisting=true)
                    fail("Replacing a regular file must not consume a competing directory.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("Destination changed during write"))
                }
                assertTrue(injected)
                assertEquals("outside directory bytes",real.readTextFresh("target.txt/keep.txt").text)
                assertTrue(real.listDirectory().none{it.name.startsWith(".astracode-backup-")})
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun directoryThatAppearsAtTheBackupMoveIsRestoredWithoutRecursiveDeletion(){
        val root=Files.createTempDirectory("safety-replace-directory-commit")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("target.txt","old")
                var injected=false
                val wrapped=object:WorkspaceStorage by real{
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        if(!injected&&sourcePath=="target.txt"&&targetPath.startsWith(".astracode-backup-")){
                            injected=true
                            real.delete(sourcePath,recursive=false)
                            real.createDirectory(sourcePath)
                            real.writeText("$sourcePath/keep.txt","late directory bytes")
                        }
                        return real.move(sourcePath,targetPath,replaceExisting)
                    }
                }
                try{
                    WorkspaceSafety.writeVerified(wrapped,"target.txt","new".toByteArray(),replaceExisting=true)
                    fail("A directory cannot be treated as a verified regular-file backup.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("Destination changed while making the verified backup"))
                }
                assertTrue(injected)
                assertEquals("late directory bytes",real.readTextFresh("target.txt/keep.txt").text)
                assertTrue(real.listDirectory().none{it.name.startsWith(".astracode-backup-")})
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun explicitOverwriteKeepsAnOutsideSameMetadataFileEdit(){
        val root=Files.createTempDirectory("safety-replace-stale")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("target.txt","old")
                var injected=false
                val wrapped=object:WorkspaceStorage by real{
                    override fun writeBytes(relativePath:String,bytes:ByteArray){
                        real.writeBytes(relativePath,bytes)
                        if(!injected&&relativePath.startsWith(".astracode-tmp-")){
                            injected=true
                            val path=root.resolve("target.txt")
                            val time=Files.getLastModifiedTime(path)
                            Files.write(path,"new".toByteArray())
                            Files.setLastModifiedTime(path,time)
                        }
                    }
                }
                try{
                    WorkspaceSafety.writeVerified(wrapped,"target.txt","replacement".toByteArray(),replaceExisting=true)
                    fail("An outside byte change invalidates the reviewed regular file.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("Destination changed during write"))
                }
                assertTrue(injected)
                assertEquals("new",real.readTextFresh("target.txt").text)
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun uncertainProviderReplacementPreservesTheVerifiedBackupAndVisibleBytes(){
        val root=Files.createTempDirectory("safety-provider-backup")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("target.txt","previous bytes")
                val wrapped=object:WorkspaceStorage by real{
                    override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        val moved=real.move(sourcePath,targetPath,replaceExisting)
                        if(sourcePath.startsWith(".astracode-tmp-")&&targetPath=="target.txt"){
                            real.writeText(targetPath,"provider changed visible data")
                            throw IOException("Provider reported failure after moving")
                        }
                        return moved
                    }
                }
                try{
                    WorkspaceSafety.writeVerified(wrapped,"target.txt","replacement".toByteArray(),replaceExisting=true)
                    fail("An uncertain provider result cannot be reported as successful.")
                }catch(expected:IOException){
                    assertTrue(expected.message.orEmpty().contains("preserved in hidden backup"))
                    assertTrue(expected.message.orEmpty().contains("visible destination was not removed"))
                }
                assertEquals("provider changed visible data",real.readTextFresh("target.txt").text)
                val backup=real.listDirectory().single{it.name.startsWith(".astracode-backup-")}
                assertEquals("previous bytes",real.readTextFresh(backup.path).text)
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun verifiedProviderReplacementPreservesPreviousBytesAndRecordsRecoveryLocation(){
        val root=Files.createTempDirectory("safety-provider-success-backup")
        try{
            FileManagementSystem(root).use{real->
                real.writeText("target.txt","previous bytes")
                var attemptedBackupDelete=false
                val wrapped=object:WorkspaceStorage by real{
                    override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                    override fun delete(relativePath:String,recursive:Boolean){
                        if(relativePath.startsWith(".astracode-backup-"))attemptedBackupDelete=true
                        real.delete(relativePath,recursive)
                    }
                }
                WorkspaceSafety.writeVerified(wrapped,"target.txt","replacement".toByteArray(),replaceExisting=true)
                assertFalse("A provider's backup cannot be safely deleted by path",attemptedBackupDelete)
                assertEquals("replacement",real.readTextFresh("target.txt").text)
                val backup=real.listDirectory().single{it.name.startsWith(".astracode-backup-")}
                assertEquals("previous bytes",real.readTextFresh(backup.path).text)
                val journal=real.listDirectory(WorkspaceSafety.OPERATIONS_DIRECTORY+"/journal")
                    .map{real.readTextFresh(it.path).text}
                    .single{it.contains("operation=write-backup-retained\n")}
                val encodedBackup=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(backup.path.toByteArray(Charsets.UTF_8))
                assertTrue(journal.contains(encodedBackup))
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun trashRestoreUsesCollisionSafePaths() {
        val root = Files.createTempDirectory("safety-trash").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.writeText("notes.txt", "original")
                val record = WorkspaceSafety.moveToTrash(storage, "notes.txt", nowMillis = 1000)
                assertFalse(storage.exists("notes.txt"))
                storage.writeText("notes.txt", "new")
                try { WorkspaceSafety.restoreFromTrash(storage, record.id); fail("Must not overwrite.") }
                catch (expected: java.io.IOException) { assertTrue(expected.message.orEmpty().contains("already exists")) }
                WorkspaceSafety.restoreFromTrash(storage, record.id, "notes-restored.txt")
                assertEquals("original", storage.readText("notes-restored.txt").text)
                assertEquals("new", storage.readText("notes.txt").text)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun successfulNativeRestorePreservesAConcurrentUnknownRecordEntry() {
        val root=Files.createTempDirectory("trash-restore-late-entry")
        try {
            FileManagementSystem(root).use { real ->
                real.writeText("notes.txt","original")
                val record=WorkspaceSafety.moveToTrash(real,"notes.txt")
                val dir="${WorkspaceSafety.TRASH_DIRECTORY}/items/${record.id}"
                val wrapped=object:WorkspaceStorage by real {
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry {
                        val moved=real.move(sourcePath,targetPath,replaceExisting)
                        if(sourcePath=="$dir/payload")real.writeText("$dir/late.txt","outside writer's data")
                        return moved
                    }
                }
                assertEquals("notes.txt",WorkspaceSafety.restoreFromTrash(wrapped,record.id))
                assertEquals("original",real.readTextFresh("notes.txt").text)
                assertEquals("outside writer's data",real.readTextFresh("$dir/late.txt").text)
                assertTrue(real.exists("$dir/item.properties"))
                assertFalse(real.exists("$dir/payload"))
                assertTrue(WorkspaceSafety.listTrash(real).none{it.id==record.id})
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun failedMoveToTrashDoesNotRecursivelyDeleteAnUnknownRecordEntry() {
        val root=Files.createTempDirectory("trash-failed-move-late-entry")
        try {
            FileManagementSystem(root).use { real ->
                real.writeText("notes.txt","original")
                var stagedDir=""
                val wrapped=object:WorkspaceStorage by real {
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry {
                        if(sourcePath=="notes.txt"&&targetPath.endsWith("/payload")){
                            stagedDir=targetPath.substringBeforeLast('/')
                            real.writeText("$stagedDir/late.txt","outside writer's data")
                            throw IOException("Injected move failure before publication")
                        }
                        return real.move(sourcePath,targetPath,replaceExisting)
                    }
                }
                try {
                    WorkspaceSafety.moveToTrash(wrapped,"notes.txt")
                    fail("Injected move must fail")
                } catch(expected:IOException) {
                    assertTrue(expected.message.orEmpty().contains("Injected move failure"))
                }
                assertTrue(stagedDir.isNotEmpty())
                assertEquals("original",real.readTextFresh("notes.txt").text)
                assertEquals("outside writer's data",real.readTextFresh("$stagedDir/late.txt").text)
                assertFalse(real.exists("$stagedDir/payload"))
                assertTrue(WorkspaceSafety.listTrash(real).isEmpty())
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun lateEntryAtNativeShellDeletionGateSurvivesSuccessfulRestore() {
        val root=Files.createTempDirectory("trash-restore-final-cleanup-race")
        try {
            FileManagementSystem(root).use { real ->
                real.writeText("notes.txt","original")
                val record=WorkspaceSafety.moveToTrash(real,"notes.txt")
                val dir="${WorkspaceSafety.TRASH_DIRECTORY}/items/${record.id}"
                var injected=false
                var recursiveRequested=false
                val wrapped=object:WorkspaceStorage by real {
                    override fun delete(relativePath:String,recursive:Boolean) {
                        if(relativePath==dir&&!injected){
                            injected=true
                            recursiveRequested=recursive
                            real.writeText("$dir/late.txt","arrived at the final cleanup gate")
                        }
                        real.delete(relativePath,recursive)
                    }
                }
                assertEquals("notes.txt",WorkspaceSafety.restoreFromTrash(wrapped,record.id))
                assertTrue(injected)
                assertFalse("The record shell is never recursively removed",recursiveRequested)
                assertEquals("arrived at the final cleanup gate",real.readTextFresh("$dir/late.txt").text)
                assertEquals("original",real.readTextFresh("notes.txt").text)
                assertTrue(WorkspaceSafety.listTrash(real).isEmpty())
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun nativeTrashShellCleanupDeletesOnlyExactMetadataAndProviderShellIsRetained() {
        val root=Files.createTempDirectory("trash-shell-identity")
        try {
            FileManagementSystem(root).use { real ->
                real.writeText("normal.txt","normal")
                val normal=WorkspaceSafety.moveToTrash(real,"normal.txt")
                val normalDir="${WorkspaceSafety.TRASH_DIRECTORY}/items/${normal.id}"
                WorkspaceSafety.restoreFromTrash(real,normal.id)
                assertFalse("An unchanged native shell is cleaned",real.exists(normalDir))

                real.writeText("changed.txt","changed")
                val changed=WorkspaceSafety.moveToTrash(real,"changed.txt")
                val changedDir="${WorkspaceSafety.TRASH_DIRECTORY}/items/${changed.id}"
                val changedMetadata=object:WorkspaceStorage by real {
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry {
                        val moved=real.move(sourcePath,targetPath,replaceExisting)
                        if(sourcePath=="$changedDir/payload")real.writeText("$changedDir/item.properties","outside metadata")
                        return moved
                    }
                }
                assertEquals("changed.txt",WorkspaceSafety.restoreFromTrash(changedMetadata,changed.id))
                assertEquals("outside metadata",real.readTextFresh("$changedDir/item.properties").text)

                real.writeText("provider.txt","provider")
                val provider=WorkspaceSafety.moveToTrash(real,"provider.txt")
                val providerDir="${WorkspaceSafety.TRASH_DIRECTORY}/items/${provider.id}"
                var shellDeleted=false
                val providerAdapter=object:WorkspaceStorage by real {
                    override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                    override fun delete(relativePath:String,recursive:Boolean) {
                        if(relativePath.startsWith(providerDir))shellDeleted=true
                        real.delete(relativePath,recursive)
                    }
                }
                assertEquals("provider.txt",WorkspaceSafety.restoreFromTrash(providerAdapter,provider.id))
                assertFalse("A provider cannot conditionally delete the observed shell",shellDeleted)
                assertTrue(real.exists("$providerDir/item.properties"))
                assertEquals("provider",real.readTextFresh("provider.txt").text)
                assertTrue(WorkspaceSafety.listTrash(real).isEmpty())
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun trashedDirectoryRestoresNestedFilesAndEmptyDirectories() {
        val root = Files.createTempDirectory("safety-trash-directory").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.createDirectory("project")
                storage.createDirectory("project/src")
                storage.createDirectory("project/src/nested")
                storage.createDirectory("project/empty")
                storage.writeText("project/src/Main.kt", "fun main() = Unit")
                storage.writeText("project/src/nested/config.json", "{\"enabled\":true}")

                val record = WorkspaceSafety.moveToTrash(storage, "project")
                assertFalse(storage.exists("project"))
                assertTrue(WorkspaceSafety.listTrash(storage).any { it.id == record.id })

                WorkspaceSafety.restoreFromTrash(storage, record.id)

                assertEquals("fun main() = Unit", storage.readText("project/src/Main.kt").text)
                assertEquals("{\"enabled\":true}", storage.readText("project/src/nested/config.json").text)
                assertTrue(storage.exists("project/empty"))
                assertTrue(WorkspaceSafety.listTrash(storage).none { it.id == record.id })
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun directoryRestoreCollisionKeepsNestedDataInTrashUntilAlternateRestore() {
        val root = Files.createTempDirectory("safety-trash-directory-collision").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.createDirectory("project")
                storage.createDirectory("project/src")
                storage.writeText("project/src/Main.kt", "original data")
                val record = WorkspaceSafety.moveToTrash(storage, "project")

                storage.createDirectory("project")
                storage.createDirectory("project/src")
                storage.writeText("project/src/Main.kt", "newer data")
                try {
                    WorkspaceSafety.restoreFromTrash(storage, record.id)
                    fail("Restore must not replace an existing directory.")
                } catch (expected: java.io.IOException) {
                    assertTrue(expected.message.orEmpty().contains("already exists"))
                }

                assertTrue(WorkspaceSafety.listTrash(storage).any { it.id == record.id })
                assertEquals("newer data", storage.readText("project/src/Main.kt").text)

                WorkspaceSafety.restoreFromTrash(storage, record.id, "project-recovered")
                assertEquals("original data", storage.readText("project-recovered/src/Main.kt").text)
                assertEquals("newer data", storage.readText("project/src/Main.kt").text)
                assertTrue(WorkspaceSafety.listTrash(storage).none { it.id == record.id })
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun trashCanHandleMultipleItemsAndJournalEachOperation() {
        val root = Files.createTempDirectory("safety-multiple-trash").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.writeText("one.txt", "one")
                storage.writeText("two.txt", "two")
                WorkspaceSafety.moveToTrash(storage, "one.txt", nowMillis = 1000)
                WorkspaceSafety.moveToTrash(storage, "two.txt", nowMillis = 2000)
                assertEquals(2, WorkspaceSafety.listTrash(storage).size)
                assertEquals(2, storage.listDirectory(WorkspaceSafety.OPERATIONS_DIRECTORY + "/journal").size)
                assertFalse(storage.exists("one.txt"))
                assertFalse(storage.exists("two.txt"))
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun verifiedCopyLocksPathsAndPreservesBytesForNewAndExistingTargets() {
        val root = Files.createTempDirectory("safety-copy-verified").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val original = byteArrayOf(0, 1, -1, -128, 42)
                storage.writeBytes("source.bin", original)
                WorkspaceSafety.copyVerified(storage, "source.bin", "copy.bin")
                assertArrayEquals(original, storage.readBytes("copy.bin"))
                storage.writeBytes("copy.bin", byteArrayOf(2, 3, 4))
                WorkspaceSafety.copyVerified(storage, "source.bin", "copy.bin", replaceExisting = true)
                assertArrayEquals(original, storage.readBytes("copy.bin"))
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun systemRecoveryPathsAreHiddenFromSearchAndCannotBeUserTargets() {
        val root = Files.createTempDirectory("safety-reserved-paths").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.writeText(".astracode-tmp-abandoned", "partial")
                storage.writeText("nested/.astracode-backup-orphan", "backup")
                storage.writeText(".gitignore", "ordinary hidden file")
                assertTrue(WorkspaceSafety.isReservedPath("nested/.astracode-backup-orphan"))
                assertTrue(WorkspaceSafety.search(storage, WorkspaceSearchOptions(includeHidden = true)).none {
                    it.path.startsWith(".astracode-") || it.path.contains("/.astracode-")
                })
                assertTrue(WorkspaceSafety.healthReport(storage).largestFiles.none { it.first.startsWith(".astracode-") })
                assertTrue(WorkspaceSafety.search(storage, WorkspaceSearchOptions(includeHidden = true)).any { it.path == ".gitignore" })
                try { WorkspaceSafety.validatePath("nested/.astracode-backup-orphan"); fail("Reserved paths must be rejected.") }
                catch (_: SecurityException) { }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun trashRetentionDeletesOnlyExpiredValidEntries() {
        val root = Files.createTempDirectory("safety-trash-retention").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.writeText("old.txt", "old")
                val record = WorkspaceSafety.moveToTrash(storage, "old.txt", nowMillis = 1000)
                storage.writeText("keep.txt", "keep")
                assertEquals(1, WorkspaceSafety.cleanupExpiredTrash(storage, nowMillis = 10000, retentionMillis = 5000))
                assertTrue(WorkspaceSafety.listTrash(storage).none { it.id == record.id })
                assertEquals("keep", storage.readText("keep.txt").text)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun previewSearchDuplicatesAndHealthReportWork() {
        val root = Files.createTempDirectory("safety-preview").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.writeBytes("a.txt", "same".toByteArray())
                storage.writeBytes("b.txt", "same".toByteArray())
                storage.writeBytes("c.txt", "diff".toByteArray())
                assertEquals("same", WorkspaceSafety.preview(storage, "a.txt").text)
                assertTrue(WorkspaceSafety.findDuplicates(storage).groups.any { it.paths.containsAll(listOf("a.txt", "b.txt")) })
                assertTrue(WorkspaceSafety.search(storage, WorkspaceSearchOptions(query = "a.txt")).any { it.path == "a.txt" })
                val health = WorkspaceSafety.healthReport(storage)
                assertEquals(3, health.fileCount)
                assertEquals(12L, health.totalBytes)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun searchLimitIsKeptWithinOneDirectoryAndAcrossNestedMatches() {
        val root=Files.createTempDirectory("safety-search-limit")
        try {
            FileManagementSystem(root).use { real ->
                // A single directory with more matches than the entire result
                // budget used to append every matching entry.
                real.writeText("a.txt","same")
                real.writeText("b.txt","same")
                real.writeText("c.txt","same")
                real.createDirectory("nested")
                real.writeText("nested/d.txt","same")
                real.writeText("nested/e.txt","same")
                val storage=object:WorkspaceStorage by real {
                    override fun readBytes(relativePath:String):ByteArray {
                        fail("Name/metadata search must not read contents")
                        return byteArrayOf()
                    }
                }
                val flat=WorkspaceSafety.search(storage,WorkspaceSearchOptions(extension="txt",maxResults=2))
                assertEquals(2,flat.size)
                assertEquals(2,flat.map{it.path}.distinct().size)
                assertTrue(flat.all{it.path.endsWith(".txt")})
                val nested=WorkspaceSafety.search(storage,WorkspaceSearchOptions(query="nested",maxResults=1))
                assertEquals(1,nested.size)
                assertTrue(nested.single().path.startsWith("nested/"))
                assertEquals(5,WorkspaceSafety.search(storage,WorkspaceSearchOptions(extension="txt",maxResults=10)).size)
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun duplicateScanDoesNotHashBeyondRequestedLimitOrReportAnIncompleteResult() {
        val root=Files.createTempDirectory("safety-duplicate-limit")
        try {
            FileManagementSystem(root).use { real ->
                real.writeText("a.txt","same")
                real.writeText("b.txt","same")
                real.writeText("c.txt","same")
                real.createDirectory("nested")
                real.writeText("nested/d.txt","same")
                var reads=0
                val storage=object:WorkspaceStorage by real {
                    override fun readBytes(relativePath:String):ByteArray {
                        reads++
                        return real.readBytes(relativePath)
                    }
                }
                for(limit in listOf(2,3)) {
                    try {
                        WorkspaceSafety.findDuplicates(storage,maxFiles=limit)
                        fail("An incomplete duplicate scan must not report a complete result")
                    } catch(expected:IOException) {
                        assertTrue(expected.message.orEmpty().contains("${limit}-file limit"))
                    }
                    assertEquals("No file content read before rejecting an incomplete scan",0,reads)
                }
                // Exactly the limit is accepted when the traversal really
                // ends; all original files remain untouched.
                val scan=WorkspaceSafety.findDuplicates(storage,maxFiles=4)
                assertEquals(4,reads)
                assertEquals(0,scan.skippedFiles)
                assertEquals(listOf("a.txt","b.txt","c.txt","nested/d.txt"),scan.groups.single().paths)
                assertEquals(4L,scan.groups.single().sizeBytes)
                scan.groups.single().paths.forEach{assertEquals("same",real.readTextFresh(it).text)}
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun healthReportCountsDirectoriesWithoutLeakingRecoveryArtifacts() {
        val root = Files.createTempDirectory("safety-health-directories").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.createDirectory("src")
                storage.createDirectory("src/main")
                storage.writeBytes("src/main/App.kt", "fun main()".toByteArray())
                storage.writeBytes(".astracode-backup-orphan", "backup".toByteArray())
                val report = WorkspaceSafety.healthReport(storage)
                assertEquals(1, report.fileCount)
                assertEquals(2, report.directoryCount)
                assertEquals("src/main/App.kt", report.largestFiles.single().first)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun batchRenameHandlesCyclesAndRejectsDuplicateTargets() {
        val root = Files.createTempDirectory("safety-batch-rename").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                storage.writeText("a.txt", "A")
                storage.writeText("b.txt", "B")
                try {
                    WorkspaceSafety.batchRename(storage, "", mapOf("a.txt" to "same", "b.txt" to "same"))
                    fail("Duplicate targets must fail.")
                } catch (_: java.io.IOException) {
                    assertEquals("A", storage.readText("a.txt").text)
                    assertEquals("B", storage.readText("b.txt").text)
                }
                assertEquals(2, WorkspaceSafety.batchRename(storage, "", mapOf("a.txt" to "b.txt", "b.txt" to "a.txt")).size)
                assertEquals("A", storage.readText("b.txt").text)
                assertEquals("B", storage.readText("a.txt").text)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun verifiedWritePreservesContentsAndBlocksTraversal() {
        val root = Files.createTempDirectory("safety-write").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                WorkspaceSafety.writeVerified(storage, "config.json", "{\"v\":1}".toByteArray())
                WorkspaceSafety.writeVerified(storage, "config.json", "{\"v\":2}".toByteArray())
                assertArrayEquals("{\"v\":2}".toByteArray(), storage.readBytes("config.json"))
                try { WorkspaceSafety.writeVerified(storage, "../outside.txt", byteArrayOf(1)); fail("Traversal must fail.") }
                catch (_: SecurityException) { assertFalse(Files.exists(root.parentFile.toPath().resolve("outside.txt"))) }
                try { WorkspaceSafety.validatePath(".astracode-trash/items"); fail("Recovery paths must be reserved.") }
                catch (_: SecurityException) { }
            }
        } finally { root.deleteRecursively() }
    }
}
