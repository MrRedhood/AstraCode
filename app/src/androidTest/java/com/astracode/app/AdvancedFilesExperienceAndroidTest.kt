package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import java.util.UUID

class AdvancedFilesExperienceAndroidTest{
    @get:Rule val compose=createComposeRule()
    @Test fun workspaceAssociationAndReadOnlyArchiveSnapshot(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-files").toFile()
        val name=UUID.randomUUID().toString()
        val preferences=context.getSharedPreferences("advanced-files-tests",Context.MODE_PRIVATE)
        try{
            val initial=WorkspaceFileAssociations(preferences,name)
            initial.set("example.apk",LocalFileAssociation.ARCHIVE)
            assertEquals(LocalFileAssociation.ARCHIVE,WorkspaceFileAssociations(preferences,name).get("next.apk"))
            assertEquals(LocalFileAssociation.DEFAULT,WorkspaceFileAssociations(preferences,name+"other").get("next.apk"))
            val archive=root.resolve("sample.zip")
            fun write(value:String){
                ZipOutputStream(archive.outputStream()).use{out->out.putNextEntry(ZipEntry("src/main.txt"));out.write(value.toByteArray());out.closeEntry()}
            }
            write("old")
            FileManagementSystem(root.toPath()).use{storage->
                val previous=readVirtualArchive(storage,"sample.zip",context.cacheDir)
                assertEquals("old",readVirtualArchive(storage,"sample.zip",context.cacheDir,"src/main.txt",previous.digest).preview)
                assertFalse(root.resolve("src").exists())
                write("new")
                assertThrows(IllegalArgumentException::class.java){readVirtualArchive(storage,"sample.zip",context.cacheDir,"src/main.txt",previous.digest)}
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun destinationNavigationKeepsSourceAndManagedRenameInvalidatesExactReview(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"dual-pane-review").toFile()
        val name=UUID.randomUUID().toString()
        val preferences=context.getSharedPreferences("advanced-files-tests",Context.MODE_PRIVATE)
        data class Handoff(val paths:Set<String>,val destination:String,val operation:String)
        val handoffs=mutableListOf<Handoff>()
        var showing by mutableStateOf(true)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.createDirectory("source")
                storage.createDirectory("dest")
                storage.writeText("source/one.txt","Exact original")
                storage.writeText("dest/existing.txt","Do not overwrite")
                try{
                    compose.setContent{
                        AstraCodeTheme{
                            if(showing)AdvancedWorkspaceFiles(storage,"source",WorkspaceFileAssociations(preferences,name),false,
                                onOpen={},onProperties={},onBrowse={},
                                onBatch={paths,dest,kind->handoffs+=Handoff(paths,dest,kind)},
                                onDismiss={showing=false})
                        }
                    }
                    fun await(tag:String){
                        compose.waitUntil(10000){compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
                    }
                    fun openEntry(pane:String,path:String){
                        val tag="advanced-files-entry-$pane-$path"
                        compose.onNodeWithTag("advanced-files-list-$pane").performScrollToNode(hasTestTag(tag))
                        compose.onNodeWithTag(tag).assertIsDisplayed().performTouchInput{click(center)}
                    }
                    fun selectEntry(pane:String,path:String){
                        val tag="advanced-files-select-$pane-$path"
                        compose.onNodeWithTag("advanced-files-list-$pane").performScrollToNode(hasTestTag(tag))
                        compose.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled().performTouchInput{click(center)}
                    }
                    await("advanced-files-select-Left-source/one.txt")
                    selectEntry("Left","source/one.txt")
                    compose.onNodeWithTag("advanced-files-source-Left").assertIsSelected()
                    compose.onNodeWithTag("advanced-files-source-Right").assertIsNotEnabled()
                    compose.onNodeWithText("1 selected · from Left").assertIsDisplayed()
                    // Opening the other pane as a destination previously
                    // flipped the source to Right despite an existing
                    // Left selection. This is the actual pane navigation.
                    await("advanced-files-entry-Right-dest")
                    openEntry("Right","dest")
                    await("advanced-files-select-Right-dest/existing.txt")
                    compose.onNodeWithTag("advanced-files-select-Right-dest/existing.txt").assertIsNotEnabled()
                    compose.onNodeWithTag("advanced-files-source-Left").assertIsSelected()
                    compose.onNodeWithText("Destination /dest").assertIsDisplayed()
                    compose.onNodeWithTag("advanced-files-copy").performScrollTo().assertIsEnabled().performTouchInput{click(center)}
                    compose.onNodeWithText("source/one.txt → dest/one.txt").assertIsDisplayed()
                    compose.onNodeWithTag("advanced-files-review-continue").assertIsDisplayed()
                    assertTrue(handoffs.isEmpty())

                    // Real workspace storage publishes a managed rename
                    // event while the first exact review is still open.
                    storage.move("source/one.txt","source/renamed.txt",replaceExisting=false)
                    compose.waitUntil(10000){
                        compose.onAllNodesWithTag("advanced-files-review-continue").fetchSemanticsNodes().isEmpty()&&
                        compose.onAllNodesWithTag("advanced-files-select-Left-source/renamed.txt").fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithTag("advanced-files-select-Left-source/one.txt").assertDoesNotExist()
                    compose.onNodeWithTag("advanced-files-selection").assertDoesNotExist()
                    compose.onNodeWithTag("advanced-files-notice").assertTextContains("Selected paths changed",substring=true)
                    compose.onNodeWithTag("advanced-files-copy").assertIsNotEnabled()
                    assertTrue(handoffs.isEmpty())
                    assertFalse(storage.exists("dest/one.txt"))

                    selectEntry("Left","source/renamed.txt")
                    compose.onNodeWithText("Destination /dest").assertIsDisplayed()
                    compose.onNodeWithTag("advanced-files-copy").performScrollTo().assertIsEnabled().performTouchInput{click(center)}
                    compose.onNodeWithText("source/renamed.txt → dest/renamed.txt").assertIsDisplayed()
                    compose.onNodeWithTag("advanced-files-review-continue").assertIsDisplayed().assertIsEnabled().performTouchInput{click(center)}
                    compose.runOnIdle{
                        assertEquals(listOf(Handoff(setOf("source/renamed.txt"),"dest","copy")),handoffs)
                    }
                    // This first review only hands off to the existing final
                    // confirmation; it may not perform a mutation itself.
                    assertFalse(storage.exists("dest/renamed.txt"))
                    assertEquals("Exact original",storage.readText("source/renamed.txt").text)
                    assertEquals("Do not overwrite",storage.readText("dest/existing.txt").text)
                }finally{
                    compose.runOnIdle{showing=false}
                    compose.waitForIdle()
                }
            }
        }finally{root.deleteRecursively()}
    }
}
