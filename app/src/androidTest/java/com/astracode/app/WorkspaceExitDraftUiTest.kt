package com.astracode.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Focused actual Activity regression included in API26 and UI36 suites. */
@RunWith(AndroidJUnit4::class)
class WorkspaceExitDraftUiTest {
    @get:Rule
    val composeRule=createAndroidComposeRule<MainActivity>()

    // Each test enters a fresh app-managed workspace via the real Activity
    // startup path. Do not clear existing workspace files, records or grants.
    private fun withFreshWorkspace(test:(File,String,String)->Unit) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val workspacePrefs=context.getSharedPreferences("astracode_workspace",Context.MODE_PRIVATE)
        val prefs=context.getSharedPreferences("astracode_ai_preferences",Context.MODE_PRIVATE)
        val keys=listOf("named_workspaces","active_workspace_id","active_document_uri")
        val previous=keys.associateWith{workspacePrefs.getString(it,null)}
        val hadAuto=prefs.contains("editor_auto_save")
        val previousAuto=prefs.getBoolean("editor_auto_save",true)
        val id="managed-"+UUID.randomUUID().toString()
        val name="Exit guard fixture "+id.takeLast(8)
        val root=Files.createDirectory(newManagedWorkspacePath(context.filesDir.toPath(),id)).toFile()
        val fixtureRecords=File(context.noBackupFilesDir,"project-history/"+contentId(id.toByteArray()))
        try{
            val bookmarks=previous["named_workspaces"]?.let{runCatching{JSONArray(it)}.getOrNull()}?:JSONArray()
            bookmarks.put(JSONObject().put("id",id).put("name",name))
            assertTrue(workspacePrefs.edit().putString("named_workspaces",bookmarks.toString())
                .putString("active_workspace_id",id).remove("active_document_uri").commit())
            assertTrue(prefs.edit().putBoolean("editor_auto_save",false).commit())
            test(root,id,name)
        }finally{
            // On failure, close the Activity before removing the fixture, so
            // no live editor can write another copy after our cleanup.
            try{composeRule.activityRule.scenario.close()}
            finally{
                val restore=workspacePrefs.edit()
                for((key,value) in previous){if(value==null)restore.remove(key) else restore.putString(key,value)}
                assertTrue(restore.commit())
                val autoRestore=prefs.edit()
                if(hadAuto)autoRestore.putBoolean("editor_auto_save",previousAuto) else autoRestore.remove("editor_auto_save")
                assertTrue(autoRestore.commit())
                deleteManagedWorkspaceTree(context.filesDir.toPath(),id)
                fixtureRecords.deleteRecursively()
            }
        }
    }

    private fun recreateToFiles(id:String,name:String){
        composeRule.activityRule.scenario.recreate()
        composeRule.waitUntil(10_000){
            runCatching{composeRule.onNodeWithTag("home-active-workspace")
                .assertIsDisplayed().assertTextContains(name);true}.getOrDefault(false)
        }
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(id,context.getSharedPreferences("astracode_workspace",Context.MODE_PRIVATE)
            .getString("active_workspace_id",null))
        composeRule.onNodeWithTag("bottom-nav-files").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("workspace-files-screen").assertIsDisplayed()
    }

    private fun currentEditableEditorText():String=composeRule.onNodeWithTag("file-editor-input")
        .fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    // Read and edit the real workspace source buffer, then hide it without closing its tab.
    private fun exitFixtureBuffer(name:String,expected:String,replacement:String?=null){
        val file=composeRule.onNodeWithTag("entry-"+name)
        composeRule.waitUntil(10_000){runCatching{file.assertIsDisplayed()}.isSuccess}
        file.performClick()
        composeRule.waitUntil(10_000){runCatching{currentEditableEditorText()==expected}.getOrDefault(false)}
        if(replacement!=null){
            composeRule.onNodeWithTag("file-editor-input").performTextReplacement(replacement)
            assertEquals(replacement,currentEditableEditorText())
        }
        composeRule.onNodeWithTag("editor-back").assertIsDisplayed().performClick()
        assertFilesWithoutEditor()
    }

    private fun assertFilesWithoutEditor(){
        composeRule.onNodeWithTag("workspace-files-screen").assertIsDisplayed()
        composeRule.onNodeWithTag("file-editor-input").assertDoesNotExist()
        composeRule.onNodeWithTag("workspace-exit-drafts").assertDoesNotExist()
    }

    private fun displayed(tag:String):Boolean=runCatching{
        composeRule.onNodeWithTag(tag).assertIsDisplayed()
    }.isSuccess

    private fun backState():String{
        var focusState="window unavailable"
        runCatching{composeRule.activityRule.scenario.onActivity{activity->
            val imeVisible=ViewCompat.getRootWindowInsets(activity.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime())
            focusState="windowFocus=${activity.hasWindowFocus()}, IME=$imeVisible, finishing=${activity.isFinishing}"
        }}
        // Report only the actual relevant surfaces, not fixture source text.
        return "$focusState; Files=${displayed("workspace-files-screen")}, " +
            "Home=${displayed("home-active-workspace")}, editor=${displayed("file-editor-input")}, " +
            "exitDialog=${displayed("workspace-exit-drafts")}"
    }

    private fun exitHardwareBack(){
        // The app must release editor focus itself when leaving the file;
        // test-side IME hiding could race a restored tab's caret focus and
        // mask the real navigation defect. Wait for the actual Activity
        // window and insets before dispatching a single hardware Back.
        // A null root-insets snapshot is not evidence that the IME is gone.
        // Observe the actual focused window with known, hidden IME insets
        // across two Android frames (not just one transient pre-layout sample).
        var consecutiveReadyFrames=0
        var framePending=false
        try{
            composeRule.waitUntil(5_000){
                var ready=false
                composeRule.activityRule.scenario.onActivity{activity->
                    fun windowReady():Boolean=
                        activity.hasWindowFocus() &&
                            ViewCompat.getRootWindowInsets(activity.window.decorView)
                                ?.isVisible(WindowInsetsCompat.Type.ime())==false
                    if(!windowReady())consecutiveReadyFrames=0
                    if(consecutiveReadyFrames<2&&!framePending){
                        framePending=true
                        android.view.Choreographer.getInstance().postFrameCallback {
                            framePending=false
                            consecutiveReadyFrames=if(windowReady())consecutiveReadyFrames+1 else 0
                        }
                    }
                    ready=consecutiveReadyFrames>=2&&windowReady()
                }
                ready
            }
        }catch(failure:Throwable){
            if(failure !is AssertionError&&failure !is Exception)throw failure
            throw AssertionError("Back window was not ready: ${backState()}",failure)
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
    }

    private fun exitFromFilesToDecision(count:Int){
        // First Back is ordinary Files -> Home; second is the attempted exit
        // while the editor is hidden but its open buffers remain dirty.
        assertFilesWithoutEditor()
        exitHardwareBack()
        try{
            composeRule.waitUntil(5_000){
                displayed("home-active-workspace")&&runCatching{
                    composeRule.onNodeWithText("Welcome back",substring=true).assertIsDisplayed()
                }.isSuccess
            }
        }catch(failure:Throwable){
            if(failure !is AssertionError&&failure !is Exception)throw failure
            throw AssertionError("A single Back from Files did not reach Home: ${backState()}",failure)
        }
        composeRule.onNodeWithTag("workspace-files-screen").assertDoesNotExist()
        composeRule.onNodeWithTag("file-editor-input").assertDoesNotExist()
        exitHardwareBack()
        composeRule.onNodeWithTag("workspace-exit-drafts").assertIsDisplayed()
        composeRule.onNodeWithText(if(count==1)"One open file has unsaved changes." else "$count open files have unsaved changes.").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-exit-save").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("workspace-exit-keep").assertIsDisplayed()
    }

    private fun assertExplicitExitFinished(timeoutMillis:Long=5_000){
        val scenario=composeRule.activityRule.scenario
        val deadline=android.os.SystemClock.uptimeMillis()+timeoutMillis
        while(scenario.state!=androidx.lifecycle.Lifecycle.State.DESTROYED&&android.os.SystemClock.uptimeMillis()<deadline){
            android.os.SystemClock.sleep(25)
        }
        assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED,scenario.state)
    }

    @Test
    fun rootBackPreservesAllHiddenDraftsAndFailedSaveDoesNotClose()=withFreshWorkspace{root,id,name->
        val a=File(root,"ExitA.txt").apply{writeText("original A")}
        val b=File(root,"ExitB.txt").apply{writeText("original B")}
        recreateToFiles(id,name)
        exitFixtureBuffer(a.name,"original A","draft A")
        exitFixtureBuffer(b.name,"original B","draft B")
        exitFromFilesToDecision(2)
        composeRule.onNodeWithTag("workspace-exit-keep").performClick()
        composeRule.onNodeWithTag("workspace-exit-drafts").assertDoesNotExist()
        composeRule.activityRule.scenario.onActivity{assertTrue(!it.isFinishing)}
        assertEquals("original A",a.readText())
        assertEquals("original B",b.readText())

        composeRule.onNodeWithTag("bottom-nav-files").performClick()
        exitFixtureBuffer(a.name,"draft A")
        exitFixtureBuffer(b.name,"draft B")
        // A legitimate external writer changed B after we loaded it.
        // A may save; the conditional save of B must keep its draft and disk bytes.
        b.writeText("newer disk B")
        exitFromFilesToDecision(2)
        composeRule.onNodeWithTag("workspace-exit-save").performClick()
        composeRule.waitUntil(15_000){runCatching{
            composeRule.onNodeWithTag("workspace-exit-problem").assertIsDisplayed()
        }.isSuccess}
        composeRule.onNodeWithTag("workspace-exit-problem").assertTextContains("ExitB.txt",substring=true)
        composeRule.onNodeWithTag("workspace-exit-drafts").assertIsDisplayed()
        composeRule.activityRule.scenario.onActivity{assertTrue(!it.isFinishing)}
        assertEquals("draft A",a.readText())
        assertEquals("newer disk B",b.readText())
        composeRule.onNodeWithTag("workspace-exit-keep").performClick()
        composeRule.onNodeWithTag("workspace-exit-drafts").assertDoesNotExist()
        composeRule.onNodeWithTag("home-active-workspace").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom-nav-files").performClick()
        exitFixtureBuffer(a.name,"draft A")
        exitFixtureBuffer(b.name,"draft B")

        exitFromFilesToDecision(1)
        val discard=composeRule.onNodeWithTag("workspace-exit-discard")
        if(!runCatching{discard.assertIsDisplayed()}.isSuccess)discard.performScrollTo()
        discard.assertTextContains("Close without saving").assertIsEnabled().performClick()
        assertExplicitExitFinished()
        assertEquals("draft A",a.readText())
        assertEquals("newer disk B",b.readText())
    }

    @Test
    fun rootBackSaveAllPersistsHiddenDraftsBeforeExplicitClose()=withFreshWorkspace{root,id,name->
        val a=File(root,"ExitSavedA.txt").apply{writeText("first")}
        val b=File(root,"ExitSavedB.txt").apply{writeText("second")}
        recreateToFiles(id,name)
        exitFixtureBuffer(a.name,"first","saved A")
        exitFixtureBuffer(b.name,"second","saved B")
        exitFromFilesToDecision(2)
        composeRule.onNodeWithTag("workspace-exit-save").performClick()
        assertExplicitExitFinished(15_000)
        assertEquals("saved A",a.readText())
        assertEquals("saved B",b.readText())
    }


    @Test
    fun visibleHistoryButtonsUseOnlyActiveWorkspaceBufferAndKeepSavedBytes()=withFreshWorkspace{root,id,name->
        val a=File(root,"HistoryA.txt").apply{writeText("original A")}
        val b=File(root,"HistoryB.txt").apply{writeText("original B")}
        recreateToFiles(id,name)
        fun open(file:File,expected:String){
            val entry=composeRule.onNodeWithTag("entry-"+file.name)
            composeRule.waitUntil(10_000){runCatching{entry.assertIsDisplayed()}.isSuccess}
            entry.performClick()
            composeRule.waitUntil(10_000){runCatching{currentEditableEditorText()==expected}.getOrDefault(false)}
        }
        fun expectText(value:String){
            composeRule.waitUntil(5_000){runCatching{currentEditableEditorText()==value}.getOrDefault(false)}
            assertEquals(value,currentEditableEditorText())
        }
        val undo=composeRule.onNodeWithTag("editor-undo")
        val redo=composeRule.onNodeWithTag("editor-redo")
        val save=composeRule.onNodeWithTag("save-file-button")
        fun tapHistory(redoAction:Boolean){
            (if(redoAction)redo else undo).assertIsDisplayed().assertIsEnabled().performTouchInput{click(center)}
        }

        open(a,"original A")
        undo.assertIsDisplayed().assertIsNotEnabled()
        redo.assertIsDisplayed().assertIsNotEnabled()
        for(button in listOf(undo,redo)){
            val bounds=button.getUnclippedBoundsInRoot()
            assertTrue("History controls need real accessible targets",bounds.right-bounds.left>=48.dp&&bounds.bottom-bounds.top>=48.dp)
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("new A")
        expectText("new A")
        undo.assertIsEnabled();redo.assertIsNotEnabled()
        assertEquals("original A",a.readText())
        tapHistory(false);expectText("original A")
        undo.assertIsNotEnabled();redo.assertIsEnabled();save.assertIsNotEnabled()
        tapHistory(true);expectText("new A")
        undo.assertIsEnabled();redo.assertIsNotEnabled()
        save.assertIsEnabled().performClick()
        composeRule.waitUntil(10_000){a.readText()=="new A"&&runCatching{save.assertIsNotEnabled()}.isSuccess}
        // Undo remains useful after saving, but cannot silently change disk bytes.
        tapHistory(false);expectText("original A")
        assertEquals("new A",a.readText());save.assertIsEnabled()
        tapHistory(true);expectText("new A")
        assertEquals("new A",a.readText());save.assertIsNotEnabled()

        composeRule.onNodeWithTag("editor-back").assertIsDisplayed().performClick()
        assertFilesWithoutEditor()
        open(b,"original B")
        undo.assertIsNotEnabled();redo.assertIsNotEnabled()
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("new B")
        expectText("new B");tapHistory(false);expectText("original B")
        assertEquals("new A",a.readText());assertEquals("original B",b.readText())
        composeRule.onNodeWithTag("editor-back").assertIsDisplayed().performClick()
        assertFilesWithoutEditor()
        open(a,"new A")
        undo.assertIsEnabled();redo.assertIsNotEnabled();save.assertIsNotEnabled()
        assertEquals("new A",a.readText());assertEquals("original B",b.readText())
    }
}
