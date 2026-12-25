package com.astracode.app.storage

import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorageType
import com.astracode.filesystem.WorkspaceStorage
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceSyncTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test fun manualSyncRejectsManagedLocalAndUnselectedOrUnapprovedExternalTrees(){
        val first="content://documents.example/tree/first"
        val second="content://documents.example/tree/second"
        val saved=setOf(first,second)
        fun rejects(workspace:String,local:Boolean,activeTree:String?,target:String,allowed:Set<String>){
            assertTrue(runCatching{
                reviewManualWorkspaceSync(workspace,local,activeTree,target,allowed,"src/Main.kt",emptyList(),true)
            }.isFailure)
        }
        rejects("managed-123",true,null,first,saved)
        rejects("managed-123",true,null,"managed-123",setOf("managed-123"))
        rejects("private",false,null,first,saved)
        rejects("private",true,null,second,setOf(first))
        rejects(first,false,first,second,saved)
        rejects(first,false,first,first,setOf(second))
        assertEquals(null,normalizeWorkspaceSyncLink(WorkspaceSyncLink("src","managed-123","src")))
    }

    @Test fun reviewedManualSyncBindsBothDirectionsToSameSelectedTreeAndExactPaths(){
        val first="content://documents.example/tree/first"
        val second="content://documents.example/tree/second"
        val links=listOf(WorkspaceSyncLink("project",first,"external-project"),WorkspaceSyncLink("project",second,"other-project"))
        val fromPrivate=reviewManualWorkspaceSync("private",true,null,first,setOf(first,second),"project/src/Main.kt",links,true)
        val fromExternal=reviewManualWorkspaceSync(first,false,first,first,setOf(first,second),"external-project/src/Main.kt",links,false)
        assertEquals("project/src/Main.kt",fromPrivate.privatePath)
        assertEquals("external-project/src/Main.kt",fromPrivate.externalPath)
        assertEquals(fromPrivate.copy(appToExternal=false),fromExternal)
        assertEquals(links,fromPrivate.updatedLinks)
        val changed=reviewManualWorkspaceSync("private",true,null,second,setOf(first,second),"project/src/Main.kt",links,true)
        assertEquals("other-project/src/Main.kt",changed.externalPath)
        assertFalse(fromPrivate==changed)
    }

    @Test fun noReplaceFolderCopyKeepsATargetCreatedDuringSourceRead(){
        FileManagementSystem(temporaryFolder.newFolder("source-race").toPath()).use{actualSource->
            FileManagementSystem(temporaryFolder.newFolder("target-race").toPath()).use{target->
                actualSource.writeText("project/Note.txt","source snapshot")
                var injected=false
                val source=object:WorkspaceStorage by actualSource{
                    override fun readBytes(relativePath:String):ByteArray{
                        val bytes=actualSource.readBytes(relativePath)
                        if(!injected&&relativePath=="project/Note.txt"){
                            injected=true
                            target.writeText("mirror/Note.txt","outside destination bytes")
                        }
                        return bytes
                    }
                }
                val failure=runCatching{syncWorkspaceEntry(source,"project",target,"mirror",overwriteExisting=false)}.exceptionOrNull()
                assertTrue(failure is IOException)
                assertTrue(injected)
                assertEquals("source snapshot",actualSource.readTextFresh("project/Note.txt").text)
                assertEquals("outside destination bytes",target.readTextFresh("mirror/Note.txt").text)
            }
        }
    }

    @Test fun noReplaceCopyRefusesACompetingTargetAtMovePublication(){
        FileManagementSystem(temporaryFolder.newFolder("source-commit-race").toPath()).use{source->
            FileManagementSystem(temporaryFolder.newFolder("target-commit-race").toPath()).use{actualTarget->
                source.writeText("source.txt","source snapshot")
                var injected=false
                val target=object:WorkspaceStorage by actualTarget{
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        if(targetPath=="target.txt"){
                            assertFalse(replaceExisting)
                            injected=true
                            actualTarget.writeText(targetPath,"outside publication bytes")
                        }
                        return actualTarget.move(sourcePath,targetPath,replaceExisting)
                    }
                }
                val failure=runCatching{syncWorkspaceEntry(source,"source.txt",target,"target.txt",overwriteExisting=false)}.exceptionOrNull()
                assertTrue(failure is IOException)
                assertTrue(injected)
                assertEquals("source snapshot",source.readTextFresh("source.txt").text)
                assertEquals("outside publication bytes",actualTarget.readTextFresh("target.txt").text)
                assertTrue(actualTarget.listDirectory().none{it.name.startsWith(".astracode-new-")})
            }
        }
    }

    @Test fun providerRenameMustResolveThePostRenameIdentityWithoutAmbiguity(){
        val moved="content://documents/tree/project/document/new-id"
        val old="content://documents/tree/project/document/old-id"
        val actual=ProviderRenameIdentity("target.txt",moved,FileEntryType.FILE)
        requireProviderRenameIdentity("target.txt",moved,FileEntryType.FILE,listOf(actual))
        for(candidates in listOf(
            emptyList(),
            listOf(actual.copy(uri=old)),
            listOf(actual,actual.copy(uri=old)),
            listOf(actual.copy(name="target (1).txt")),
            listOf(actual.copy(type=FileEntryType.DIRECTORY)),
        )){
            assertTrue(runCatching{requireProviderRenameIdentity("target.txt",moved,FileEntryType.FILE,candidates)}.exceptionOrNull() is IOException)
        }
        assertTrue(runCatching{requireProviderRenameIdentity("target.txt",old,FileEntryType.FILE,listOf(actual))}.isFailure)
    }

    @Test fun uncertainProviderCopyPreservesTheDestinationInsteadOfClaimingOrRevertingIt(){
        FileManagementSystem(temporaryFolder.newFolder("source-provider-copy").toPath()).use{source->
            FileManagementSystem(temporaryFolder.newFolder("target-provider-copy").toPath()).use{actualTarget->
                source.writeText("source.txt","source snapshot")
                val target=object:WorkspaceStorage by actualTarget{
                    override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                    override fun move(sourcePath:String,targetPath:String,replaceExisting:Boolean):FileEntry{
                        val moved=actualTarget.move(sourcePath,targetPath,replaceExisting)
                        if(targetPath=="target.txt")throw IOException("Provider failed after publication")
                        return moved
                    }
                }
                val failure=runCatching{syncWorkspaceEntry(source,"source.txt",target,"target.txt",overwriteExisting=false)}.exceptionOrNull()
                assertTrue(failure is IOException)
                assertTrue(failure?.message.orEmpty().contains("destination was not removed"))
                assertEquals("source snapshot",source.readTextFresh("source.txt").text)
                assertEquals("source snapshot",actualTarget.readTextFresh("target.txt").text)
            }
        }
    }

    @Test fun verifiedNoReplaceTreeCopyPreservesBinaryBytesAndRemovesParts(){
        FileManagementSystem(temporaryFolder.newFolder("source-verified-copy").toPath()).use{source->
            FileManagementSystem(temporaryFolder.newFolder("target-verified-copy").toPath()).use{target->
                val binary=byteArrayOf(0,1,-1,-128,42)
                source.writeBytes("project/nested/data.bin",binary)
                source.writeText("project/README.txt","source")
                syncWorkspaceEntry(source,"project",target,"mirror",overwriteExisting=false)
                assertArrayEquals(binary,target.readBytes("mirror/nested/data.bin"))
                assertEquals("source",target.readTextFresh("mirror/README.txt").text)
                assertTrue(target.scanTree().none{it.name.startsWith(".astracode-new-")})
            }
        }
    }

    @Test fun copyFailureDoesNotPruneExistingDestinationChildren() {
        FileManagementSystem(temporaryFolder.newFolder("source-failure").toPath()).use { source ->
            FileManagementSystem(temporaryFolder.newFolder("target-failure").toPath()).use { actual ->
                val target = object : WorkspaceStorage by actual {
                    override fun writeBytes(relativePath: String, bytes: ByteArray) =
                        if (relativePath == "mirror/new.txt") throw IOException("Fixture write rejected")
                        else actual.writeBytes(relativePath,bytes)
                }
                source.writeText("project/new.txt","not copied")
                actual.writeText("mirror/only-target.txt","keep until copy succeeds")
                val failure = runCatching { syncWorkspaceEntry(source,"project",target,"mirror") }.exceptionOrNull()
                assertTrue(failure is IOException)
                assertEquals("keep until copy succeeds",actual.readText("mirror/only-target.txt").text)
            }
        }
    }

    @Test fun mirrorRefusesProviderRenamedNewFileWithoutPruningAnyDestinationOnlyItems() {
        FileManagementSystem(temporaryFolder.newFolder("source-renamed-mirror").toPath()).use { source ->
            FileManagementSystem(temporaryFolder.newFolder("target-renamed-mirror").toPath()).use { actual ->
                // Model a provider that returns success after publishing bytes
                // under an extension-appended name, just as SAF can do.
                val target = object : WorkspaceStorage by actual {
                    override val storageType: WorkspaceStorageType get() = WorkspaceStorageType.DOCUMENT_TREE
                    override fun writeBytes(relativePath: String, bytes: ByteArray) {
                        actual.writeBytes(if (relativePath == "mirror/README") "$relativePath.txt" else relativePath, bytes)
                    }
                }
                val original = byteArrayOf(0,1,-1,10)
                source.writeBytes("project/README", original)
                actual.writeText("mirror/stale.txt", "destination-only data")
                actual.writeText("mirror/another.txt", "foreign data")
                val failure = runCatching { syncWorkspaceEntry(source,"project",target,"mirror") }.exceptionOrNull()
                assertTrue(failure is IOException)
                assertTrue(failure?.message.orEmpty().contains("exact destination file"))
                assertFalse(actual.exists("mirror/README"))
                assertArrayEquals(original, actual.readBytes("mirror/README.txt"))
                assertArrayEquals(original, source.readBytes("project/README"))
                assertEquals("destination-only data", actual.readTextFresh("mirror/stale.txt").text)
                assertEquals("foreign data", actual.readTextFresh("mirror/another.txt").text)
            }
        }
    }

    @Test fun mirrorRefusesIncorrectFinalBytesWithoutPruningDestinationOnlyData() {
        FileManagementSystem(temporaryFolder.newFolder("source-corrupt-mirror").toPath()).use { source ->
            FileManagementSystem(temporaryFolder.newFolder("target-corrupt-mirror").toPath()).use { actual ->
                val target = object : WorkspaceStorage by actual {
                    override val storageType: WorkspaceStorageType get() = WorkspaceStorageType.DOCUMENT_TREE
                    override fun writeBytes(relativePath: String, bytes: ByteArray) {
                        val finalBytes = if (relativePath == "mirror/asset.bin") bytes.copyOf().apply { this[0] = 42 } else bytes
                        actual.writeBytes(relativePath, finalBytes)
                    }
                }
                val original = byteArrayOf(0,1,-1,10)
                val observed = byteArrayOf(42,1,-1,10)
                source.writeBytes("project/asset.bin", original)
                actual.writeText("mirror/stale.txt", "keep until copy is verified")
                val failure = runCatching { syncWorkspaceEntry(source,"project",target,"mirror") }.exceptionOrNull()
                assertTrue(failure is IOException)
                assertTrue(failure?.message.orEmpty().contains("destination bytes"))
                assertArrayEquals(original, source.readBytes("project/asset.bin"))
                // An uncertain visible publication is retained for inspection,
                // never deleted as part of speculative rollback.
                assertArrayEquals(observed, actual.readBytes("mirror/asset.bin"))
                assertEquals("keep until copy is verified", actual.readTextFresh("mirror/stale.txt").text)
            }
        }
    }

    @Test fun overlappingSourceAndDestinationAreRejectedBeforeCreatingAnything() {
        FileManagementSystem(temporaryFolder.newFolder("overlap").toPath()).use { storage ->
            storage.writeText("project/src/Note.kt","keep")
            for ((source,target) in listOf("project" to "project/src/new","project/src" to "project")) {
                assertTrue(runCatching { syncWorkspaceEntry(storage,source,storage,target) }.exceptionOrNull() is IOException)
            }
            assertFalse(storage.exists("project/src/new"))
            assertEquals("keep",storage.readText("project/src/Note.kt").text)
        }
    }

    @Test fun typeConflictsAndNestedRecoveryCopiesAreNotRemovedByAMirror() {
        FileManagementSystem(temporaryFolder.newFolder("mirror-source").toPath()).use { source ->
            FileManagementSystem(temporaryFolder.newFolder("mirror-target").toPath()).use { target ->
                source.writeText("project/item","new file")
                target.writeText("other/item/existing.txt","unchanged")
                assertTrue(runCatching { syncWorkspaceEntry(source,"project",target,"other") }.exceptionOrNull() is IOException)
                assertEquals("unchanged",target.readText("other/item/existing.txt").text)
                target.writeText("mirror/stale/.astracode-backup-test","backup")
                assertTrue(runCatching { syncWorkspaceEntry(source,"project",target,"mirror") }.isFailure)
                assertEquals("backup",target.readText("mirror/stale/.astracode-backup-test").text)
            }
        }
    }

    @Test fun providerMoveNeverDeletesTheCompleteCopyWhenOriginalRemovalFails() {
        val source = temporaryFolder.newFolder("move-source")
        val target = temporaryFolder.newFolder("move-target")
        val first = java.io.File(source,"first.txt").apply { writeText("first bytes") }
        val second = java.io.File(source,"second.txt").apply { writeText("second bytes") }
        var refreshed = false
        val failure = runCatching {
            finishProviderMove("source","target",
                copy = { for (child in listOf(first,second)) child.copyTo(java.io.File(target,child.name)) },
                verifyCopy = { assertTrue(java.io.File(target,"first.txt").isFile) },
                removeSource = { assertTrue(first.delete()); throw IOException("Fixture failed deleting second child") },
                refreshPartial = { refreshed = true })
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertTrue(failure!!.message!!.contains("copy at 'target' was kept"))
        assertTrue(refreshed)
        assertFalse(first.exists())
        assertEquals("first bytes",java.io.File(target,"first.txt").readText())
        assertEquals("second bytes",java.io.File(target,"second.txt").readText())
        assertTrue(second.exists())
    }

    @Test fun providerSaveRefusesKnownExternalContentChangeBeforeAnyWrite() {
        val backup = "previous version".toByteArray()
        val live = "external edit during backup".toByteArray()
        var writes = 0
        try { requireUnchangedProviderBytes(backup,live); writes++ } catch (_: IOException) {}
        assertEquals(0,writes)
        assertArrayEquals("external edit during backup".toByteArray(),live)
        requireUnchangedProviderBytes(backup,backup.copyOf())
    }

    @Test fun providerMoveKeepsBothCopiesWhenTheSourceChangesDuringCopy() {
        FileManagementSystem(temporaryFolder.newFolder("provider-reverify").toPath()).use { files ->
            files.writeText("source.txt","snapshot")
            var removed = false
            val failure = runCatching {
                finishProviderMove("source.txt","target.txt",
                    copy = {
                        syncWorkspaceEntry(files,"source.txt",files,"target.txt",overwriteExisting = false)
                        files.writeText("source.txt","a newer external edit")
                    },
                    verifyCopy = { verifyWorkspaceMoveCopy(files,"source.txt","target.txt") },
                    removeSource = { removed = true; files.delete("source.txt",false) },
                    refreshPartial = {})
            }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertFalse(removed)
            assertEquals("a newer external edit",files.readText("source.txt").text)
            assertEquals("snapshot",files.readText("target.txt").text)
        }
    }

    @Test fun uniqueProviderMoveStillVerifiesAndRemovesOriginalAfterSuccessfulCopy(){
        FileManagementSystem(temporaryFolder.newFolder("provider-unique-move").toPath()).use{real->
            val bytes=byteArrayOf(0,1,-1,42)
            real.writeBytes("source/nested/data.bin",bytes)
            real.createDirectory("source/empty")
            val provider=object:WorkspaceStorage by real{
                override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
            }
            finishProviderMove("source","target",
                copy={syncWorkspaceEntry(provider,"source",provider,"target",overwriteExisting=false)},
                verifyCopy={verifyWorkspaceMoveCopy(provider,"source","target")},
                removeSource={real.delete("source",recursive=true)},
                refreshPartial={throw AssertionError("Successful move must not be refreshed as partial")})
            assertFalse(real.exists("source"))
            assertArrayEquals(bytes,real.readBytes("target/nested/data.bin"))
            assertTrue(real.listDirectory("target/empty").isEmpty())
        }
    }

    @Test fun duplicateProviderDisplayNamesAfterCopyMustRetainEverySourceDocument(){
        FileManagementSystem(temporaryFolder.newFolder("provider-duplicate-name").toPath()).use{real->
            real.writeText("source/Note.txt","copied original")
            var injected=false
            var removed=false
            var refreshed=false
            val provider=object:WorkspaceStorage by real{
                override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                override fun listDirectory(relativePath:String):List<FileEntry>{
                    val entries=real.listDirectory(relativePath)
                    // A normal filesystem cannot contain two identical names.
                    // Model two distinct real documents exposed by SAF with one
                    // display name after copying; path reads resolve the first.
                    if(injected&&relativePath=="source")return entries.map{entry->
                        if(entry.name=="Uncopied.txt")entry.copy(name="Note.txt",path="source/Note.txt") else entry
                    }
                    return entries
                }
            }
            val failure=runCatching{
                finishProviderMove("source","target",
                    copy={
                        syncWorkspaceEntry(provider,"source",provider,"target",overwriteExisting=false)
                        real.writeText("source/Uncopied.txt","different newly arrived document")
                        injected=true
                    },
                    verifyCopy={verifyWorkspaceMoveCopy(provider,"source","target")},
                    removeSource={removed=true;real.delete("source",recursive=true)},
                    refreshPartial={refreshed=true})
            }.exceptionOrNull()
            assertTrue(injected)
            assertTrue(failure is IOException)
            assertTrue(failure?.cause?.message.orEmpty().contains("ambiguous move entries"))
            assertFalse("No source deletion may start",removed)
            assertTrue(refreshed)
            assertEquals("copied original",real.readTextFresh("source/Note.txt").text)
            assertEquals("different newly arrived document",real.readTextFresh("source/Uncopied.txt").text)
            assertEquals("copied original",real.readTextFresh("target/Note.txt").text)
            assertFalse(real.exists("target/Uncopied.txt"))
        }
    }

    @Test fun duplicateProviderDestinationNamesMustNotCountAsOneVerifiedCopy(){
        FileManagementSystem(temporaryFolder.newFolder("provider-duplicate-target").toPath()).use{real->
            real.writeText("source/Note.txt","source bytes")
            var injected=false
            var removed=false
            val provider=object:WorkspaceStorage by real{
                override val storageType:WorkspaceStorageType get()=WorkspaceStorageType.DOCUMENT_TREE
                override fun listDirectory(relativePath:String):List<FileEntry>{
                    val entries=real.listDirectory(relativePath)
                    if(injected&&relativePath=="target")return entries.map{entry->
                        if(entry.name=="Other.txt")entry.copy(name="Note.txt",path="target/Note.txt") else entry
                    }
                    return entries
                }
            }
            val failure=runCatching{
                finishProviderMove("source","target",
                    copy={
                        syncWorkspaceEntry(provider,"source",provider,"target",overwriteExisting=false)
                        real.writeText("target/Other.txt","foreign destination")
                        injected=true
                    },
                    verifyCopy={verifyWorkspaceMoveCopy(provider,"source","target")},
                    removeSource={removed=true;real.delete("source",recursive=true)},
                    refreshPartial={})
            }.exceptionOrNull()
            assertTrue(injected)
            assertTrue(failure is IOException)
            assertFalse(removed)
            assertEquals("source bytes",real.readTextFresh("source/Note.txt").text)
            assertEquals("source bytes",real.readTextFresh("target/Note.txt").text)
            assertEquals("foreign destination",real.readTextFresh("target/Other.txt").text)
        }
    }

    @Test
    fun syncMirrorsNestedFilesPreservesBinaryBytesAndRemovesStaleItems() {
        val sourceRoot = temporaryFolder.newFolder("source").toPath()
        val targetRoot = temporaryFolder.newFolder("target").toPath()
        FileManagementSystem(sourceRoot).use { source ->
            FileManagementSystem(targetRoot).use { target ->
                source.writeText("project/README.txt", "updated project")
                source.writeText("project/src/Main.kt", "fun main() = Unit")
                val binary = byteArrayOf(0, 1, 0x7f, 0x80.toByte(), 0xff.toByte(), 0)
                source.writeBytes("project/assets/resource.bin", binary)
                target.writeText("mirror/stale.txt", "this should be removed")

                syncWorkspaceEntry(source, "project", target, "mirror", overwriteExisting = true)

                assertEquals("updated project", target.readText("mirror/README.txt").text)
                assertEquals("fun main() = Unit", target.readText("mirror/src/Main.kt").text)
                assertArrayEquals(binary, target.readBytes("mirror/assets/resource.bin"))
                assertFalse(target.exists("mirror/stale.txt"))
                assertTrue(target.exists("mirror/src/Main.kt"))
            }
        }
    }

    @Test
    fun persistedSyncLinksRejectReservedAndUnsafePaths() {
        val normal = WorkspaceSyncLink("project", "content://workspace-tree", "project")
        assertEquals(normal, normalizeWorkspaceSyncLink(normal))
        assertEquals(
            null,
            normalizeWorkspaceSyncLink(
                WorkspaceSyncLink(".ASTRACODE-TRASH", "content://workspace-tree", "project"),
            ),
        )
        assertEquals(
            null,
            normalizeWorkspaceSyncLink(
                WorkspaceSyncLink("project", "content://workspace-tree", "folder/../outside"),
            ),
        )
        assertEquals(
            null,
            normalizeWorkspaceSyncLink(
                WorkspaceSyncLink("project", "", "project"),
            ),
        )
    }

    @Test
    fun syncDoesNotCopyOrDeleteReservedRecoveryFilesInsideFolders() {
        val sourceRoot = temporaryFolder.newFolder("source-reserved").toPath()
        val targetRoot = temporaryFolder.newFolder("target-reserved").toPath()
        FileManagementSystem(sourceRoot).use { source ->
            FileManagementSystem(targetRoot).use { target ->
                source.createDirectory("project")
                source.writeText("project/README.txt", "normal workspace content")
                source.writeText("project/.ASTRACODE-backup-orphan", "private recovery payload")
                target.createDirectory("mirror")
                target.writeText("mirror/.ASTRACODE-backup-target", "destination recovery payload")
                target.writeText("mirror/stale.txt", "stale workspace item")

                syncWorkspaceEntry(source, "project", target, "mirror", overwriteExisting = true)

                assertEquals("normal workspace content", target.readText("mirror/README.txt").text)
                assertFalse(target.exists("mirror/.ASTRACODE-backup-orphan"))
                assertTrue(source.exists("project/.ASTRACODE-backup-orphan"))
                assertTrue(target.exists("mirror/.ASTRACODE-backup-target"))
                assertEquals("destination recovery payload", target.readText("mirror/.ASTRACODE-backup-target").text)
                assertFalse(target.exists("mirror/stale.txt"))
            }
        }
    }

    @Test
    fun syncRejectsCaseVariantReservedSourceAndDestinationPaths() {
        val sourceRoot = temporaryFolder.newFolder("source-reserved-root").toPath()
        val targetRoot = temporaryFolder.newFolder("target-reserved-root").toPath()
        FileManagementSystem(sourceRoot).use { source ->
            FileManagementSystem(targetRoot).use { target ->
                source.createDirectory(".ASTRACODE-TRASH")
                source.writeText(".ASTRACODE-TRASH/recovery.txt", "must remain private")
                source.writeText("visible.txt", "normal data")

                try {
                    syncWorkspaceEntry(source, ".ASTRACODE-TRASH", target, "copied-trash", overwriteExisting = true)
                    throw AssertionError("Reserved source paths must not be synced.")
                } catch (_: SecurityException) {
                    // Expected.
                }
                try {
                    syncWorkspaceEntry(source, "visible.txt", target, ".ASTRACODE-OPERATIONS", overwriteExisting = true)
                    throw AssertionError("Reserved destination paths must not be synced.")
                } catch (_: SecurityException) {
                    // Expected.
                }

                assertFalse(target.exists("copied-trash"))
                assertFalse(target.exists(".ASTRACODE-OPERATIONS"))
                assertEquals("must remain private", source.readText(".ASTRACODE-TRASH/recovery.txt").text)
            }
        }
    }

    @Test
    fun syncRefusesToOverwriteWhenAsked() {
        val sourceRoot = temporaryFolder.newFolder("source").toPath()
        val targetRoot = temporaryFolder.newFolder("target").toPath()
        FileManagementSystem(sourceRoot).use { source ->
            FileManagementSystem(targetRoot).use { target ->
                source.writeText("source.txt", "source")
                target.writeText("target.txt", "keep target")

                try {
                    syncWorkspaceEntry(source, "source.txt", target, "target.txt", overwriteExisting = false)
                    throw AssertionError("Expected destination conflict")
                } catch (expected: IOException) {
                    assertEquals("The destination already exists: target.txt", expected.message)
                }

                assertEquals("keep target", target.readText("target.txt").text)
            }
        }
    }
    @Test
    fun workspaceSyncBatchMirrorsParentAndRemovesLinksInsideDeletedSources() {
        val parent = WorkspaceSyncLink("app", "content://tree-a", "app")
        val deletedFolder = WorkspaceSyncLink("app/src", "content://tree-a", "app/src")
        val deletedFile = WorkspaceSyncLink("app/src/Main.kt", "content://tree-a", "app/src/Main.kt")
        val unrelated = WorkspaceSyncLink("notes", "content://tree-a", "notes")

        val plan = planWorkspaceSyncBatch(
            activeWorkspaceId = "private",
            links = listOf(parent, deletedFolder, deletedFile, unrelated),
            deletedPaths = listOf("app/src"),
            changedPaths = listOf("app/bundle.zip"),
        )

        assertEquals(setOf(deletedFolder, deletedFile), plan.linksToRemove)
        assertEquals(setOf(parent), plan.linksToMirror)
        assertFalse(unrelated in plan.linksToRemove)
        assertFalse(unrelated in plan.linksToMirror)
    }

    @Test
    fun workspaceSyncBatchOnlyPlansLinksForTheActiveExternalTree() {
        val parent = WorkspaceSyncLink("private/app", "content://tree-a", "remote/app")
        val deletedFolder = WorkspaceSyncLink("private/app/src", "content://tree-a", "remote/app/src")
        val otherTree = WorkspaceSyncLink("private/app", "content://tree-b", "remote/app")

        val plan = planWorkspaceSyncBatch(
            activeWorkspaceId = "content://tree-a",
            links = listOf(parent, deletedFolder, otherTree),
            deletedPaths = listOf("remote/app/src"),
            changedPaths = listOf("remote/app/bundle.zip"),
        )

        assertEquals(setOf(deletedFolder), plan.linksToRemove)
        assertEquals(setOf(parent), plan.linksToMirror)
        assertFalse(otherTree in plan.linksToRemove)
        assertFalse(otherTree in plan.linksToMirror)
    }

}
