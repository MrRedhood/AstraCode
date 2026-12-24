package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileEntryType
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
}
