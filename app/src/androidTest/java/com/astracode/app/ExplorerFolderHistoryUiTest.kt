package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.astracode.connectors.WorkspaceGit
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.models.AtelierFileItem
import com.astracode.ui.screens.FilesScreen
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ExplorerFolderHistoryDomainAndroidTest {
    @Test fun actualWorkspaceHistoryPersistsEncryptedAndRejectsStaleWrite(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id=UUID.randomUUID().toString()
        val records=ProjectRecords(context,id)
        val other=ProjectRecords(context,UUID.randomUUID().toString())
        try{
            val a=observeFolderHistory(records,"")
            val b=observeFolderHistory(records,"src/private-feature-fixture")
            val c=observeFolderHistory(records,"docs")
            val restored=loadFolderHistory(ProjectRecords(context,id))
            assertEquals(c,restored)
            assertEquals(ExplorerFolderHistory(),loadFolderHistory(other))
            val jumped=observeFolderHistory(records,"src/private-feature-fixture",FolderHistoryIntent(restored,1,"src/private-feature-fixture"))
            assertEquals(1,jumped.cursor)
            assertEquals(c.entries,jumped.entries)
            assertTrue(runCatching{clearFolderHistory(records,b,"src/private-feature-fixture")}.isFailure)
            assertEquals(jumped,loadFolderHistory(records))
            assertTrue(runCatching{observeFolderHistory(records,"not-visited",active={false})}.isFailure)
            assertEquals(jumped,loadFolderHistory(records))
            val ciphertext=File(context.noBackupFilesDir,"project-history/"+contentId(id.toByteArray())+"/"+EXPLORER_FOLDER_HISTORY_SLOT).readBytes()
            assertFalse(ciphertext.toString(Charsets.ISO_8859_1).contains("private-feature-fixture"))
            val cleared=clearFolderHistory(records,jumped,"src/private-feature-fixture")
            assertEquals(listOf("src/private-feature-fixture"),cleared.entries)
            assertEquals(cleared,loadFolderHistory(records))
            assertTrue(a.entries.single().isEmpty())
        }finally{records.save(EXPLORER_FOLDER_HISTORY_SLOT,emptyMap())}
    }

    @Test fun verifiesRealDirectoriesAndRefusesMissingFilesLinksAndProtectedPaths()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"history-root").toFile()
        val outside=Files.createTempDirectory(context.cacheDir.toPath(),"history-outside").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.createDirectory("src/main")
                storage.createDirectory("secrets")
                storage.writeText("regular.txt","test")
                Files.createSymbolicLink(root.toPath().resolve("link"),outside.toPath())
                assertTrue(verifyHistoryFolder(storage,""))
                assertTrue(verifyHistoryFolder(storage,"src/main"))
                assertFalse(verifyHistoryFolder(storage,"missing"))
                assertFalse(verifyHistoryFolder(storage,"regular.txt"))
                assertFalse(verifyHistoryFolder(storage,"link"))
                assertTrue(runCatching{verifyHistoryFolder(storage,"secrets")}.isFailure)
                assertTrue(runCatching{verifyHistoryFolder(storage,"../outside")}.isFailure)
                storage.delete("src/main")
                assertFalse(verifyHistoryFolder(storage,"src/main"))
            }
        }finally{root.deleteRecursively();outside.deleteRecursively()}
    }
}

class ExplorerFolderHistoryUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun actualExplorerFolderNavigationBackForwardAndStaleRecent(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id=UUID.randomUUID().toString();val records=ProjectRecords(context,id)
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"history-ui").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.createDirectory("docs")
                storage.createDirectory("src/lib")
                storage.writeText("src/lib/Fixture.kt","val fixture=1")
                var directory by mutableStateOf("")
                var recreation by mutableIntStateOf(0)
                var historyEnabled by mutableStateOf(true)
                fun rows(path:String)=storage.listDirectory(path).map{entry->
                    AtelierFileItem(entry.path,entry.name,if(entry.type==FileEntryType.DIRECTORY)"Folder"else"File",
                        entry.type==FileEntryType.DIRECTORY,entry.sizeBytes,"fixture")
                }
                compose.setContent{AstraCodeTheme{
                    key(recreation){
                        val access=ExplorerNavigatorAccess(storage,records,id,directory,null,emptyList(),
                            {true},{path->directory=path.substringBeforeLast('/',"")},{_,_->},{_,_->})
                        FilesScreen(navigate={},rootName="Fixture",currentDirectory=directory,storageLabel="Private",
                            items=remember(directory){rows(directory)},expanded=emptySet(),setExpanded={},
                            revision=id to recreation,loadBranch=::rows,selectedPaths=emptySet(),selectionMode=false,
                            savedWorkspaceCount=1,onAddWorkspace={},onManageWorkspaces={},onNewFile={},onNewFolder={},
                            onOpenStandaloneFile={},onManageSavedDocuments={},onOpenSafetyTools={},onSelectionModeChanged={},
                            onToggleSelection={_,_->},onBulkAction={},onOpenEntry={directory=it},onInspectEntry={},onLongPressEntry={},
                            onGoUp={directory=directory.substringBeforeLast('/',"")},navigator=access,
                            onNavigateFolder={directory=it},historyNavigationEnabled=historyEnabled)
                    }
                }}
                fun waitFolder(path:String){
                    compose.waitUntil(15_000){directory==path&&loadFolderHistory(records).current==path}
                }
                fun enter(name:String,path:String){
                    compose.onNodeWithTag("workspace-file-list").performScrollToNode(hasTestTag("entry-"+name))
                    compose.waitUntil(15_000){compose.onAllNodesWithTag("entry-"+name).fetchSemanticsNodes().isNotEmpty()}
                    if(compose.onAllNodesWithContentDescription("Enter "+name).fetchSemanticsNodes().isNotEmpty())
                        compose.onNodeWithContentDescription("Enter "+name).performClick()
                    else compose.onNodeWithTag("entry-"+name).performClick()
                    waitFolder(path)
                }
                fun back(path:String){
                    compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-history-back") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                    compose.onNodeWithTag("explorer-history-back").performClick();waitFolder(path)
                }
                waitFolder("")
                enter("docs","docs")
                compose.onNodeWithTag("workspace-go-up").performClick();waitFolder("")
                enter("src","src")
                enter("lib","src/lib")
                back("src")
                compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-history-forward") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("explorer-history-forward").performClick();waitFolder("src/lib")
                back("src")
                compose.onNodeWithTag("workspace-go-up").performClick();waitFolder("")
                compose.onNodeWithTag("explorer-history-forward").assertIsNotEnabled()
                val branched=loadFolderHistory(records)
                assertEquals(listOf("","docs","","src",""),branched.entries)
                assertTrue("src/lib" in branched.recent)
                // Recompose a fresh screen/history controller; records remain intact.
                compose.runOnIdle{recreation++}
                compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-history-open") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                assertEquals(branched,loadFolderHistory(records))
                compose.runOnIdle{historyEnabled=false}
                compose.onNodeWithTag("explorer-history-back").assertIsNotEnabled()
                compose.runOnIdle{historyEnabled=true}
                storage.delete("docs")
                compose.onNodeWithTag("explorer-history-open").performClick()
                val staleIndex=loadFolderHistory(records).recent.indexOf("docs")
                val list=compose.onNodeWithTag("explorer-history-list")
                list.performScrollToNode(hasTestTag("explorer-history-jump-"+staleIndex))
                compose.onNodeWithTag("explorer-history-jump-"+staleIndex).performClick()
                compose.waitUntil(15_000){compose.onAllNodesWithText("Folder no longer exists",substring=true).fetchSemanticsNodes().isNotEmpty()}
                assertEquals("",directory);assertEquals(branched,loadFolderHistory(records))
                compose.onNodeWithTag("explorer-history-forget-"+staleIndex).performClick()
                compose.waitUntil(15_000){"docs" !in loadFolderHistory(records).recent}
                assertFalse(storage.exists("docs"));assertTrue(storage.exists("src/lib/Fixture.kt"))
                compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-history-clear") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("explorer-history-clear").performClick()
                compose.onNodeWithTag("explorer-history-clear-confirm").performClick()
                compose.waitUntil(15_000){loadFolderHistory(records).entries==listOf("")}
                assertTrue(storage.exists("src/lib/Fixture.kt"))
            }
        }finally{records.save(EXPLORER_FOLDER_HISTORY_SLOT,emptyMap());root.deleteRecursively()}
    }
    @Test fun compactFileActionDeckPreservesRoutesAndGitFilteringAtLargeText(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id=UUID.randomUUID().toString();val records=ProjectRecords(context,id)
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"explorer-actions-ui").toFile()
        var shown by mutableStateOf(true)
        var large by mutableStateOf(false)
        var selection by mutableStateOf(false)
        var action=""
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val repository=WorkspaceGit(root);repository.initialize()
                storage.writeText("Clean.kt","val clean=1")
                repository.stage("Clean.kt")
                repository.commit(repository.summary(),"Fixture","fixture@example.invalid","Initial")
                storage.writeText("Changed.kt","val changed=2")
                val rows=listOf(
                    AtelierFileItem("Clean.kt","Clean.kt","KT",false,11,"fixture"),
                    AtelierFileItem("Changed.kt","Changed.kt","KT",false,13,"fixture")
                )
                val access=ExplorerNavigatorAccess(storage,records,id,"",null,emptyList(),{true},{},{_,_->},{_,_->})
                compose.setContent {
                    val density=LocalDensity.current.density
                    CompositionLocalProvider(LocalDensity provides Density(density,if(large)2f else 1f)){
                        AstraCodeTheme{
                            if(shown)Box(Modifier.width(if(large)240.dp else 400.dp).fillMaxHeight()){
                                FilesScreen(navigate={},rootName="Fixture",currentDirectory="",storageLabel="Private",
                                    items=rows,expanded=emptySet(),setExpanded={},revision=id to 0,loadBranch={emptyList()},
                                    selectedPaths=emptySet(),selectionMode=selection,savedWorkspaceCount=1,
                                    onAddWorkspace={},onManageWorkspaces={},onNewFile={},onNewFolder={},
                                    onOpenStandaloneFile={action="open"},onManageSavedDocuments={action="saved"},
                                    onOpenSafetyTools={action="tools"},onSelectionModeChanged={selection=it},
                                    onToggleSelection={_,_->},onBulkAction={},onOpenEntry={},onInspectEntry={},
                                    onLongPressEntry={},onGoUp={},navigator=access)
                            }
                        }
                    }
                }
                try {
                    val tags=listOf("open-standalone-file-button","manage-saved-documents-button","workspace-safety-tools",
                        "workspace-navigator","workspace-git-changes-only")
                    compose.waitUntil(15_000){compose.onAllNodesWithTag(tags.last()).fetchSemanticsNodes().isNotEmpty()}
                    fun checkActions(){
                        val deck=compose.onNodeWithTag("workspace-file-actions").assertIsDisplayed().getUnclippedBoundsInRoot()
                        for(tag in tags){
                            val bounds=compose.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled().getUnclippedBoundsInRoot()
                            assertTrue("Accessible action size: "+tag,bounds.right-bounds.left>=48.dp&&bounds.bottom-bounds.top>=48.dp)
                            assertTrue("Action remains inside the visible deck: "+tag,
                                bounds.left>=deck.left&&bounds.right<=deck.right&&bounds.top>=deck.top&&bounds.bottom<=deck.bottom)
                            val label=compose.onNodeWithTag(tag+"-label",useUnmergedTree=true).assertIsDisplayed()
                            val labelBounds=label.getUnclippedBoundsInRoot()
                            assertTrue("Label stays inside action: "+tag,labelBounds.left>=bounds.left&&labelBounds.right<=bounds.right&&
                                labelBounds.top>=bounds.top&&labelBounds.bottom<=bounds.bottom)
                            val measured=mutableListOf<TextLayoutResult>()
                            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(measured)}
                            val layout=measured.single()
                            assertFalse("Label must not visually overflow: "+tag,layout.hasVisualOverflow)
                            assertEquals(layout.layoutInput.text.length,layout.getLineEnd(layout.lineCount-1,visibleEnd=true))
                        }
                        if(!large&&deck.right-deck.left>=360.dp){
                            val top=compose.onNodeWithTag(tags.first()).getUnclippedBoundsInRoot().top
                            for(tag in tags)assertEquals("Standard pane uses a single launch row",top,
                                compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top)
                        }
                    }
                    checkActions()
                    for((index,value)in listOf("open","saved","tools").withIndex()){
                        compose.onNodeWithTag(tags[index]).performClick()
                        compose.runOnIdle{assertEquals(value,action)}
                    }
                    compose.onNodeWithTag(tags[3]).performClick()
                    compose.onNodeWithTag("explorer-navigator-tab-0").assertIsDisplayed()
                    compose.onNodeWithContentDescription("Close project navigator").performClick()
                    val git=compose.onNodeWithTag(tags.last()).assertIsNotSelected()
                    git.performClick().assertIsSelected()
                    compose.onNodeWithTag("entry-Clean.kt").assertDoesNotExist()
                    compose.onNodeWithTag("entry-Changed.kt").assertIsDisplayed()
                    git.performClick().assertIsNotSelected()
                    compose.onNodeWithTag("entry-Clean.kt").assertIsDisplayed()
                    compose.runOnIdle{selection=true}
                    compose.onNodeWithTag(tags[3]).assertIsNotEnabled()
                    git.assertIsNotEnabled()
                    compose.runOnIdle{selection=false;large=true}
                    checkActions()
                    assertTrue("Large labels wrap into another visible action row",
                        compose.onNodeWithTag(tags[3]).getUnclippedBoundsInRoot().top>
                            compose.onNodeWithTag(tags.first()).getUnclippedBoundsInRoot().top)
                    compose.onNodeWithTag(tags[1]).performClick()
                    compose.runOnIdle{assertEquals("saved",action)}
                    assertEquals("val clean=1",storage.readTextFresh("Clean.kt").text)
                    assertEquals("val changed=2",storage.readTextFresh("Changed.kt").text)
                }finally{
                    compose.runOnIdle{shown=false}
                    compose.waitForIdle()
                }
            }
        }finally{records.save(EXPLORER_FOLDER_HISTORY_SLOT,emptyMap());root.deleteRecursively()}
    }

    @Test fun switchingWorkspaceWhileFolderVerificationIsPendingCannotNavigateTheNewProject(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val a=UUID.randomUUID().toString();val b=UUID.randomUUID().toString()
        val firstRecords=ProjectRecords(context,a);val secondRecords=ProjectRecords(context,b)
        val firstRoot=Files.createTempDirectory(context.cacheDir.toPath(),"history-switch-first").toFile()
        val secondRoot=Files.createTempDirectory(context.cacheDir.toPath(),"history-switch-second").toFile()
        val first=FileManagementSystem(firstRoot.toPath());val second=FileManagementSystem(secondRoot.toPath())
        val pauseRead=AtomicBoolean(false)
        val entered=CountDownLatch(1);val resume=CountDownLatch(1);val completed=CountDownLatch(1)
        val verifiedDirectory=AtomicBoolean(false)
        // A real storage adapter with a deliberately stalled directory listing. All
        // file data and existence checks still come from the real selected directory.
        val stalled=object:WorkspaceStorage by first{
            override fun listDirectory(relativePath:String):List<FileEntry>{
                if(relativePath.isEmpty()&&pauseRead.compareAndSet(true,false)){
                    entered.countDown()
                    try{
                        check(resume.await(15,TimeUnit.SECONDS))
                        val rows=first.listDirectory(relativePath)
                        verifiedDirectory.set(rows.any{it.path=="docs"&&it.type==FileEntryType.DIRECTORY})
                        return rows
                    }finally{completed.countDown()}
                }
                return first.listDirectory(relativePath)
            }
        }
        var active by mutableIntStateOf(0)
        var directory by mutableStateOf("")
        var shown by mutableStateOf(true)
        val navigations=AtomicInteger(0)
        try{
            first.createDirectory("docs");second.createDirectory("docs")
            first.writeText("docs/first.txt","first")
            second.writeText("docs/second.txt","second")
            // Deliberately identical history and root path: comparing only history
            // or folder text cannot distinguish the two actual workspace scopes.
            fun seed(records:ProjectRecords):ExplorerFolderHistory{
                observeFolderHistory(records,"")
                observeFolderHistory(records,"docs")
                return observeFolderHistory(records,"")
            }
            val historyA=seed(firstRecords);val historyB=seed(secondRecords)
            assertEquals(historyA,historyB)
            fun rows(storage:FileManagementSystem,path:String)=storage.listDirectory(path).map{entry->
                AtelierFileItem(entry.path,entry.name,if(entry.type==FileEntryType.DIRECTORY)"Folder"else"File",
                    entry.type==FileEntryType.DIRECTORY,entry.sizeBytes,"fixture")
            }
            compose.setContent{AstraCodeTheme{CompositionLocalProvider(LocalAstraMotionAllowed provides false){if(shown){
                val storage=if(active==0)first else second
                val workspace=if(active==0)a else b
                val records=if(active==0)firstRecords else secondRecords
                val access=ExplorerNavigatorAccess(if(active==0)stalled else second,records,workspace,directory,null,emptyList(),
                    {true},{},{_,_->},{_,_->})
                FilesScreen(navigate={},rootName=if(active==0)"First"else"Second",currentDirectory=directory,storageLabel="Private",
                    items=remember(workspace,directory){rows(storage,directory)},expanded=emptySet(),setExpanded={},
                    revision=workspace to 0,loadBranch={path->rows(storage,path)},selectedPaths=emptySet(),selectionMode=false,
                    savedWorkspaceCount=2,onAddWorkspace={},onManageWorkspaces={},onNewFile={},onNewFolder={},
                    onOpenStandaloneFile={},onManageSavedDocuments={},onOpenSafetyTools={},onSelectionModeChanged={},
                    onToggleSelection={_,_->},onBulkAction={},onOpenEntry={},onInspectEntry={},onLongPressEntry={},
                    onGoUp={},navigator=access,onNavigateFolder={path->navigations.incrementAndGet();directory=path},
                    historyNavigationEnabled=true)
            }}}}
            compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-history-back") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
            pauseRead.set(true)
            compose.onNodeWithTag("explorer-history-back").assertIsDisplayed().assertIsEnabled().performClick()
            // Compose v2 coroutines must be allowed to progress into real IO; a
            // blocking latch await here can starve its test scheduler before launch.
            compose.waitUntil(5_000){entered.count==0L}
            assertEquals(0,navigations.get())
            compose.onNodeWithTag("explorer-history-activity").assertIsDisplayed()
            compose.onNodeWithTag("explorer-history-activity-motion").assertDoesNotExist()
            compose.runOnIdle{active=1}
            compose.waitUntil(15_000){
                compose.onAllNodesWithText("Second · 2 saved",substring=true).fetchSemanticsNodes().isNotEmpty()&&
                    compose.onAllNodes(hasTestTag("explorer-history-back") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1L,resume.count) // the first project is still waiting for the same verification
            resume.countDown()
            compose.waitUntil(5_000){completed.count==0L}
            assertTrue("The released verification read the real previous folder",verifiedDirectory.get())
            compose.waitForIdle()
            compose.runOnIdle{
                assertEquals(0,navigations.get())
                assertEquals("",directory)
            }
            assertEquals(historyA,loadFolderHistory(firstRecords))
            assertEquals(historyB,loadFolderHistory(secondRecords))
            assertEquals("first",first.readTextFresh("docs/first.txt").text)
            assertEquals("second",second.readTextFresh("docs/second.txt").text)
        }finally{
            resume.countDown()
            if(entered.count==0L)completed.await(5,TimeUnit.SECONDS)
            runCatching{compose.runOnIdle{shown=false};compose.waitForIdle()}
            first.close();second.close()
            firstRecords.save(EXPLORER_FOLDER_HISTORY_SLOT,emptyMap())
            secondRecords.save(EXPLORER_FOLDER_HISTORY_SLOT,emptyMap())
            firstRoot.deleteRecursively();secondRoot.deleteRecursively()
        }
    }

}
