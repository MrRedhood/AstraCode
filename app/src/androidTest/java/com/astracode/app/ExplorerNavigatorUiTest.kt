package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.WorkspaceGit
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class ExplorerNavigatorDomainAndroidTest{
    @Test fun quickNavigatorRanksRealProjectPathsAndDoesNotIndexKeysOrLinks()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-index").toFile()
        val outside=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-outside").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("app/src/main/java/demo/MainActivity.kt","class MainActivity")
                storage.writeText("app/src/main/AndroidManifest.xml","<manifest/>")
                storage.writeText("app/src/test/java/demo/HelloTest.kt","class HelloTest")
                storage.writeText("build.gradle.kts","plugins {}")
                storage.writeText("README.md","# Test project")
                storage.writeText("node_modules/sample/index.js","alert(1)")
                storage.writeText(".env","SECRET=dont-index")
                storage.writeText("keys/release.jks","not a real key")
                outside.resolve("foreign.kt").writeText("class Foreign")
                runCatching{Files.createSymbolicLink(root.toPath().resolve("foreign"),outside.toPath())}
                val index=indexExplorer(storage,includeHidden=true,includeGenerated=false)
                val paths=index.entries.map{it.path}
                assertTrue("app/src/main/java/demo/MainActivity.kt" in paths)
                assertFalse(".env" in paths)
                assertFalse("keys/release.jks" in paths)
                assertTrue(paths.none{it.startsWith("foreign")||it.startsWith("node_modules/")})
                assertTrue(index.skippedGenerated>0)
                val generated=indexExplorer(storage,includeHidden=false,includeGenerated=true)
                assertTrue(generated.entries.any{it.path=="node_modules/sample/index.js"})
                val ranked=rankExplorer(index.entries,"app MainAct",null,emptyList(),emptySet())
                assertEquals("app/src/main/java/demo/MainActivity.kt",ranked.first().path)
                assertTrue(rankExplorer(index.entries,"mntv",null,emptyList(),emptySet()).any{it.name=="MainActivity.kt"})
                assertEquals(ExplorerKind.ENTRY,index.entries.single{it.name=="AndroidManifest.xml"}.kind)
                assertEquals(ExplorerKind.TEST,index.entries.single{it.name=="HelloTest.kt"}.kind)
                assertEquals(ExplorerKind.CONFIG,index.entries.single{it.name=="build.gradle.kts"}.kind)
                assertFalse(explorerSafePath("../outside"))
                assertFalse(explorerSafePath("a/.git/config"))
                assertFalse(explorerSafePath("a/\u202eunsafe.kt"))
            }
        }finally{root.deleteRecursively();outside.deleteRecursively()}
    }

    @Test fun actualLocalGitSnapshotShowsStagedWorkingMissingAndFolderAggregate(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-git").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val git=WorkspaceGit(root);git.initialize()
                storage.writeText("app/Main.kt","val n=1\n")
                storage.writeText("Old.kt","val old=1\n")
                git.stage("app/Main.kt");git.stage("Old.kt")
                git.commit(git.summary(),"Fixture","fixture@example.invalid","Initial")
                storage.writeText("app/Main.kt","val n=2\n");git.stage("app/Main.kt")
                storage.writeText("app/Main.kt","val n=3\n")
                storage.delete("Old.kt")
                storage.writeText("New.kt","val fresh=1\n")
                val snapshot=readExplorerGit(storage)
                assertNotNull(snapshot.branch)
                assertEquals(setOf(ExplorerGitMark.STAGED,ExplorerGitMark.WORKING),snapshot.badge("app/Main.kt",false)?.marks)
                assertEquals(setOf(ExplorerGitMark.WORKING),snapshot.badge("Old.kt",false)?.marks)
                assertEquals(setOf(ExplorerGitMark.WORKING),snapshot.badge("New.kt",false)?.marks)
                assertEquals(1,snapshot.badge("app",true)?.descendants)
                assertEquals(3,snapshot.badge("",true)?.descendants)
                assertNull(snapshot.badge("Missing.kt",false))
                assertFalse(snapshot.bounded)
                val conflict=explorerGitSummary(git.summary().copy(conflicts=listOf("app/Main.kt",".env")))
                assertTrue(ExplorerGitMark.CONFLICT in requireNotNull(conflict.badge("app/Main.kt",false)).marks)
                assertFalse(".env" in conflict.paths)
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun automaticGitStatusRejectsRedirectedMetadataAndHugeWorktree(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-git-budget").toFile()
        val outside=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-git-outside").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                WorkspaceGit(root).initialize()
                storage.writeText("Main.kt","val first=1")
                assertNotNull(readExplorerGit(storage).branch)
                val ref=root.resolve(".git/refs/heads/redirect")
                Files.createSymbolicLink(ref.toPath(),outside.resolve("outside-ref").toPath())
                assertNull(readExplorerGit(storage).branch)
                Files.delete(ref.toPath())
                val config=root.resolve(".git/config")
                val original=config.readText()
                config.appendText("\n[include]\n path = "+outside.resolve("config")+"\n")
                assertNull(readExplorerGit(storage).branch)
                config.writeText(original)
                java.io.RandomAccessFile(root.resolve("huge.bin"),"rw").use{it.setLength(33L*1024*1024)}
                assertNull(readExplorerGit(storage).branch)
            }
        }finally{root.deleteRecursively();outside.deleteRecursively()}
    }

    @Test fun favoritesAreEncryptedOrderedAndWorkspaceScoped(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id=UUID.randomUUID().toString();val first=ProjectRecords(context,id);val other=ProjectRecords(context,UUID.randomUUID().toString())
        try{
            val pins=listOf(ExplorerFavorite("app/src",true,"Source folder"),ExplorerFavorite("README.md",false,"Read me"))
            saveExplorerFavorites(first,pins)
            assertEquals(pins,readExplorerFavorites(ProjectRecords(context,id)))
            assertTrue(readExplorerFavorites(other).isEmpty())
            assertTrue(runCatching{ExplorerFavorite("secret/.env",false,"Secret")}.isFailure)
            assertTrue(runCatching{saveExplorerFavorites(first,pins+pins.first())}.isFailure)
            assertEquals(pins,readExplorerFavorites(first))
            saveExplorerFavorites(first,emptyList());assertTrue(readExplorerFavorites(first).isEmpty())
        }finally{first.save(explorerFavoriteSlot,emptyMap())}
    }

    @Test fun exactCopyResumesStageAndRollsBackOnlyMatchingPublishedCopies(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-copy").toFile()
        val records=ProjectRecords(context,UUID.randomUUID().toString())
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeBytes("one.bin",byteArrayOf(1,2,3,4))
                storage.writeText("two.txt","original source")
                storage.createDirectory("copies")
                assertTrue(runCatching{prepareExplorerCopies(storage,listOf(ExplorerCopyRequest("one.bin","copies/protected.bin"))){error("Protected")}}.isFailure)
                assertFalse(storage.exists("copies/protected.bin"))
                val plan=prepareExplorerCopies(storage,listOf(ExplorerCopyRequest("one.bin","copies/a.bin"),ExplorerCopyRequest("two.txt","copies/b.txt")))
                assertFalse(storage.exists("copies/a.bin"))
                val pending=beginExplorerCopy(records,plan)
                val stage="$EXPLORER_COPY_STAGE/${plan.id}/payload-0.bin"
                // The process could stop after exact bytes reach stage but before publish.
                storage.writeBytes(stage,byteArrayOf(1,2,3,4))
                val observed=inspectExplorerCopy(storage,pending)
                assertEquals("Verified stage",observed.first().staging)
                assertEquals("Absent",observed.first().destination)
                assertTrue(runCatching{resumeExplorerCopy(storage,records,pending){error("Protected after review")}}.isFailure)
                assertFalse(storage.exists("copies/a.bin"))
                val completed=resumeExplorerCopy(storage,records,requireNotNull(readExplorerCopyJournal(records)))
                assertEquals(listOf(ExplorerCopyPhase.PUBLISHED,ExplorerCopyPhase.PUBLISHED),completed.phases)
                assertArrayEquals(byteArrayOf(1,2,3,4),storage.readBytes("copies/a.bin"))
                assertEquals("original source",storage.readText("copies/b.txt").text)
                assertFalse(storage.exists("$EXPLORER_COPY_STAGE/${plan.id}"))
                storage.writeText("copies/b.txt","new user edit")
                assertTrue(runCatching{rollbackExplorerCopy(storage,records,completed)}.isFailure)
                assertTrue(storage.exists("copies/a.bin"))
                assertEquals("new user edit",storage.readText("copies/b.txt").text)
                storage.writeText("copies/b.txt","original source")
                val rolled=rollbackExplorerCopy(storage,records,completed)
                assertEquals(listOf(ExplorerCopyPhase.TRASHED,ExplorerCopyPhase.TRASHED),rolled.phases)
                assertFalse(storage.exists("copies/a.bin"));assertFalse(storage.exists("copies/b.txt"))
                assertArrayEquals(byteArrayOf(1,2,3,4),storage.readBytes("one.bin"))
                assertEquals("original source",storage.readText("two.txt").text)
                assertEquals(setOf("copies/a.bin","copies/b.txt"),WorkspaceSafety.listTrash(storage).map{it.originalPath}.toSet())
                forgetExplorerCopy(storage,records,rolled)
                assertNull(readExplorerCopyJournal(records))
                assertEquals(2,WorkspaceSafety.listTrash(storage).size)
            }
        }finally{records.save(EXPLORER_COPY_SLOT,emptyMap());root.deleteRecursively()}
    }

    @Test fun exclusiveMutationLeaseDenialAndReleaseOnFailure(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-lease").toFile()
        val id=UUID.randomUUID().toString();val records=ProjectRecords(context,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                var allowed=false;var busy=false;var acquisitions=0;var releases=0
                val access=ExplorerNavigatorAccess(storage,records,id,"",null,emptyList(),{true},{},{_,_->},{_,_->},
                    tryBeginMutation={if(!allowed||busy)false else {busy=true;acquisitions++;true}},
                    finishMutation={busy=false;releases++})
                assertTrue(runCatching{acquireExplorerMutationLease(access).use{storage.writeText("should-not-exist.txt","bad")}}.isFailure)
                assertFalse(storage.exists("should-not-exist.txt"));assertFalse(busy);assertEquals(0,releases)
                allowed=true
                assertTrue(runCatching{acquireExplorerMutationLease(access).use{
                    assertTrue(busy);error("Fixture execution failure")
                }}.isFailure)
                assertEquals(1,acquisitions);assertEquals(1,releases);assertFalse(busy)
                acquireExplorerMutationLease(access).use{assertTrue(busy)}
                assertEquals(2,acquisitions);assertEquals(2,releases)
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun copyAmbiguousPublicationAndUnknownStageArePreserved(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-ambiguous").toFile()
        val records=ProjectRecords(context,UUID.randomUUID().toString())
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("source.txt","source")
                val plan=prepareExplorerCopies(storage,listOf(ExplorerCopyRequest("source.txt","destination.txt")))
                val pending=beginExplorerCopy(records,plan)
                storage.writeText("destination.txt","source") // copy may have landed before receipt; ownership unknown
                assertTrue(runCatching{resumeExplorerCopy(storage,records,pending)}.isFailure)
                assertTrue(runCatching{rollbackExplorerCopy(storage,records,pending)}.isFailure)
                assertEquals("source",storage.readText("destination.txt").text)
                val foreign="$EXPLORER_COPY_STAGE/${plan.id}/foreign.txt"
                storage.writeText(foreign,"unexpected")
                assertTrue(runCatching{forgetExplorerCopy(storage,records,pending)}.isFailure)
                assertTrue(storage.exists(foreign))
                assertNotNull(readExplorerCopyJournal(records))
                storage.delete(foreign)
                forgetExplorerCopy(storage,records,pending)
                assertEquals("source",storage.readText("destination.txt").text)
                assertTrue(WorkspaceSafety.listTrash(storage).isEmpty())
                assertNull(readExplorerCopyJournal(records))
            }
        }finally{records.save(EXPLORER_COPY_SLOT,emptyMap());root.deleteRecursively()}
    }
}

class ExplorerNavigatorEntryUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun userCanSearchRevealAndPersistFavoriteFromNavigator(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-ui").toFile()
        val id=UUID.randomUUID().toString();val records=ProjectRecords(context,id)
        var opened:String?=null;var revealed:String?=null;var pinUpdates=0
        val path="src/MainActivity.kt"
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText(path,"class MainActivity")
                val access=ExplorerNavigatorAccess(storage,records,id,"",path,emptyList(),{true},{revealed=it},{_,_->},{_,_->})
                var mounted by mutableStateOf(true)
                compose.setContent{AstraCodeTheme{
                    if(mounted)ExplorerNavigatorDialog(access,ExplorerGitSnapshot.unavailable("No repository"),true,{},
                        onOpen={opened=it},onReveal={revealed=it},onFavoritesChanged={pinUpdates++},onDismiss={})
                }}
                try{
                    compose.onNodeWithTag("explorer-quick-open-query").performTextInput("MainAct")
                    compose.waitUntil(15_000){compose.onAllNodesWithTag("explorer-quick-open-"+path).fetchSemanticsNodes().isNotEmpty()}
                    compose.onNodeWithTag("explorer-quick-open-"+path).performClick()
                    compose.runOnIdle{assertEquals(path,opened)}
                    compose.onNodeWithTag("explorer-reveal-"+path).performClick()
                    compose.waitUntil(15_000){revealed==path}
                    compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-pin-"+path) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                    compose.onNodeWithTag("explorer-pin-"+path).performClick()
                    compose.waitUntil(15_000){readExplorerFavorites(records).any{it.path==path}}
                    compose.waitUntil(15_000){pinUpdates>0}
                    compose.onNodeWithTag("explorer-navigator-tab-1").performScrollTo().performClick()
                    compose.onNodeWithText("MainActivity.kt",substring=false).assertExists()
                    assertEquals(path,readExplorerFavorites(ProjectRecords(context,id)).single().path)
                }finally{
                    // Dispose effects and Dialog before closing the real storage.
                    compose.runOnUiThread{mounted=false}
                    compose.waitForIdle()
                }
            }
        }finally{records.save(explorerFavoriteSlot,emptyMap());root.deleteRecursively()}
    }

    @Test fun reviewedCopyUiCreatesOnlyNewFileAndPersistsReceipt(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-copy-ui").toFile()
        val id=UUID.randomUUID().toString();val records=ProjectRecords(context,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("sample.txt","offline fixture")
                var grant=false;var leased=false;var attempts=0;var releases=0
                val access=ExplorerNavigatorAccess(storage,records,id,"",null,emptyList(),{true},{},{_,_->},{_,_->},
                    tryBeginMutation={attempts++;if(grant&&!leased){leased=true;true}else false},
                    finishMutation={leased=false;releases++})
                var mounted by mutableStateOf(true)
                compose.setContent{AstraCodeTheme{
                    if(mounted)ExplorerNavigatorDialog(access,ExplorerGitSnapshot.unavailable("No repository"),true,{},{},{},{},{})
                }}
                try{
                    compose.onNodeWithTag("explorer-navigator-tab-4").performScrollTo().performClick()
                    compose.onNodeWithTag("explorer-copy-source").performScrollTo().performTextInput("sample.txt")
                    compose.onNodeWithTag("explorer-copy-add").performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
                    val destination=compose.onNodeWithTag("explorer-copy-destination-sample.txt")
                    compose.waitUntil(15_000){runCatching{destination.assertTextContains("copy-sample.txt")}.isSuccess}
                    compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-copy-preview") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                    // The source text field can still own the IME on API 36.
                    // Invoke the real enabled accessibility action rather than
                    // delivering a tap to moving coordinates during IME resize.
                    compose.onNodeWithTag("explorer-copy-preview").performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
                    val digest=java.security.MessageDigest.getInstance("SHA-256").digest("offline fixture".toByteArray())
                        .joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
                    val exactReview="sample.txt\n→ copy-sample.txt\nSHA-256 "+digest
                    compose.waitUntil(15_000){
                        compose.onAllNodesWithText("Exact source digest and absent destinations reviewed; no files changed.",substring=false).fetchSemanticsNodes().isNotEmpty()&&
                            compose.onAllNodesWithText(exactReview,substring=false).fetchSemanticsNodes().isNotEmpty()
                    }
                    // Editing a completed preview must preserve the draft,
                    // invalidate the old plan, and never touch files or the receipt.
                    compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-copy-edit-paths") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                    compose.onNodeWithTag("explorer-copy-edit-paths").assertIsDisplayed().assertIsEnabled()
                        .performSemanticsAction(SemanticsActions.OnClick)
                    compose.waitUntil(15_000){runCatching{destination.assertTextContains("copy-sample.txt")}.isSuccess}
                    compose.onNodeWithTag("explorer-copy-apply").assertDoesNotExist()
                    assertNull(readExplorerCopyJournal(records));assertFalse(storage.exists("copy-sample.txt"))
                    compose.onNodeWithTag("explorer-copy-preview").performScrollTo().assertIsEnabled()
                        .performSemanticsAction(SemanticsActions.OnClick)
                    fun openReview(){
                        compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-copy-apply") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                        // The exact preview is now a dedicated surface. The
                        // primary action must be reachable without scrolling the old form.
                        compose.onNodeWithTag("explorer-copy-preview-ready").assertIsDisplayed()
                        compose.onNodeWithTag("explorer-copy-source").assertDoesNotExist()
                        compose.onNodeWithTag("explorer-copy-edit-paths").assertIsDisplayed().assertIsEnabled()
                        compose.onNodeWithTag("explorer-copy-apply").assertIsEnabled().assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
                        compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-copy-confirm") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                        compose.onNodeWithTag("explorer-copy-confirmation").assertExists()
                        compose.onNodeWithText(exactReview,substring=false).assertExists()
                        compose.onNodeWithTag("explorer-copy-confirm").assertIsDisplayed().assertIsEnabled()
                    }
                    openReview()
                    assertNull(readExplorerCopyJournal(records));assertFalse(storage.exists("copy-sample.txt"))
                    compose.onNodeWithTag("explorer-copy-confirm").performSemanticsAction(SemanticsActions.OnClick)
                    compose.waitUntil(15_000){attempts==1}
                    compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-copy-apply") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                    assertNull(readExplorerCopyJournal(records));assertFalse(storage.exists("copy-sample.txt"));assertEquals(0,releases)
                    compose.runOnIdle{grant=true}
                    openReview()
                    compose.onNodeWithTag("explorer-copy-confirm").performSemanticsAction(SemanticsActions.OnClick)
                    compose.waitUntil(20_000){readExplorerCopyJournal(records)?.phases==listOf(ExplorerCopyPhase.PUBLISHED)}
                    val persisted=requireNotNull(readExplorerCopyJournal(ProjectRecords(context,id))).plan.items.single()
                    assertEquals("sample.txt",persisted.source)
                    assertEquals("copy-sample.txt",persisted.destination)
                    assertEquals(digest,persisted.digest)
                    assertEquals("offline fixture",storage.readText("sample.txt").text)
                    assertEquals("offline fixture",storage.readText("copy-sample.txt").text)
                    assertTrue(storage.exists("sample.txt"))
                    compose.waitUntil(15_000){releases==1}
                    compose.runOnIdle{assertFalse(leased);assertEquals(2,attempts)}
                }finally{
                    compose.runOnUiThread{mounted=false}
                    compose.waitForIdle()
                }
            }
        }finally{records.save(EXPLORER_COPY_SLOT,emptyMap());root.deleteRecursively()}
    }
}

class WorkspaceTreeRefreshUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun expandedTreeRefreshesAfterActualCreateAndRename(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-tree").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("Before.kt","class Before")
                compose.setContent{AstraCodeTheme{
                    WorkspaceTreeDrawer(true,storage,"",null,
                        listOf(WorkspaceTreeWorkspace("root","Fixture",WorkspaceTreeWorkspaceKind.PRIVATE)),
                        "root","Fixture",{},{},{},{},{},{},{})
                }}
                compose.waitUntil(15_000){compose.onAllNodesWithTag("workspace-tree-file-Before.kt").fetchSemanticsNodes().isNotEmpty()}
                storage.writeText("New.kt","class New")
                compose.waitUntil(15_000){compose.onAllNodesWithTag("workspace-tree-file-New.kt").fetchSemanticsNodes().isNotEmpty()}
                storage.move("Before.kt","Renamed.kt",false)
                compose.waitUntil(15_000){compose.onAllNodesWithTag("workspace-tree-file-Renamed.kt").fetchSemanticsNodes().isNotEmpty()&&
                    compose.onAllNodesWithTag("workspace-tree-file-Before.kt").fetchSemanticsNodes().isEmpty()}
                compose.onNodeWithTag("workspace-tree-file-New.kt").assertExists()
            }
        }finally{root.deleteRecursively()}
    }
}
