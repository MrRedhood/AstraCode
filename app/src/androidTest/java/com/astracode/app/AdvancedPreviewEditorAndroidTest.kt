package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class AdvancedPreviewEditorAndroidTest {
    @get:Rule val compose=createComposeRule()
    @Test fun editorByteTransactionAndRecoveryVerifyExactBytes(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"editorx-bin").toFile()
        val id=UUID.randomUUID().toString()
        val records=ProjectRecords(context,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val before=byteArrayOf(1,2,3)
                val after=byteArrayOf(1,7,3)
                storage.writeBytes("fixture.bin",before)
                val edit=EditorXByteEdit("fixture.bin",before,after,false)
                applyEditorXBytes(storage,records,edit)
                assertArrayEquals(after,EditorX.readBytes(storage,"fixture.bin"))
                assertTrue(records.read(editorXByteJournal).isEmpty())
                assertTrue(runCatching{applyEditorXBytes(storage,records,edit)}.isFailure)
                val pending=edit.record()
                records.save(editorXByteJournal,pending)
                storage.writeBytes("fixture.bin",byteArrayOf(9,9,9))
                assertTrue(runCatching{recoverEditorXBytes(storage,records,pending)}.isFailure)
                assertEquals(pending,records.read(editorXByteJournal))
                storage.writeBytes("fixture.bin",after)
                recoverEditorXBytes(storage,records,pending)
                assertArrayEquals(before,storage.readBytes("fixture.bin"))
                assertTrue(records.read(editorXByteJournal).isEmpty())
            }
        }finally{records.save(editorXByteJournal,emptyMap());root.deleteRecursively()}
    }
    @Test fun actualAndroidDrawablePixelsAndProfileRoundtrip(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val source="""<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle"><solid android:color="#113355"/></shape>"""
        val bitmap=androidDrawablePreview(source,2f)
        try{assertEquals(200,bitmap.width);assertEquals(android.graphics.Color.parseColor("#113355"),bitmap.getPixel(100,100))}
        finally{bitmap.recycle()}
        assertTrue(runCatching{androidDrawablePreview("<!DOCTYPE shape SYSTEM 'file:///secret'><shape/>",2f)}.isFailure)
        val vector="""<vector xmlns:android="http://schemas.android.com/apk/res/android" android:viewportWidth="24" android:viewportHeight="24"><path android:pathData="M0,0 L24,0 L24,24 L0,24 Z" android:fillColor="#FF7700"/></vector>"""
        val rendered=androidDrawablePreview(vector,1f)
        try{assertEquals(android.graphics.Color.parseColor("#FF7700"),rendered.getPixel(50,50))}finally{rendered.recycle()}
        val project=ProjectRecords(context,UUID.randomUUID().toString())
        val profile=PreviewProfile("web/index.html","landscape",true,"hi","Web")
        project.save(advancedPreviewSlot,profile.encode())
        try{assertEquals(profile,PreviewProfile.decode(project.read(advancedPreviewSlot)))}finally{project.save(advancedPreviewSlot,emptyMap())}
    }
    @Test fun editorAndAndroidPreviewActualUserControls(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-visuals").toFile()
        val prefs=context.getSharedPreferences("advanced-visual-fixture",Context.MODE_PRIVATE)
        val id=UUID.randomUUID().toString()
        ChatPermissions(AccessLevel.FULL).save(prefs,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("app/src/main/res/layout/main.xml","""<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"><TextView android:text="@string/title"/></LinearLayout>""")
                storage.writeText("app/src/main/res/values/strings.xml","""<resources><string name="title">Base title</string></resources>""")
                storage.writeText("app/src/main/res/values-hi/strings.xml","""<resources><string name="title">Hindi title</string></resources>""")
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                run.latest={ChatAccess(null,root.path,{error("Unexpected online action")},{},shelf=run.shelf)}
                compose.setContent{
                    AstraCodeTheme{
                        val scope=rememberCoroutineScope()
                        val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.advancedPreviewPanel(true);bench.advancedEditorXPanel(true)}
                    }
                }
                compose.onNodeWithText("Android",substring=false).performScrollTo().performClick()
                compose.onNodeWithTag("advanced-preview-path").performScrollTo().performTextReplacement("app/src/main/res/layout/main.xml")
                compose.onNodeWithText("Open local preview").performScrollTo().performClick()
                compose.waitUntil(20000){!run.active&&run.status.startsWith("Completed")}
                compose.waitUntil(10000){compose.onAllNodesWithText("Base title").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Base title").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Locale qualifier, e.g. hi or en-US").performScrollTo().performTextInput("hi")
                compose.waitUntil(10000){compose.onAllNodesWithText("Hindi title").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Regex",substring=false).performScrollTo().performClick()
                compose.onNodeWithTag("editor-x-regex").performScrollTo().performTextInput("[0-9]+")
                compose.onNodeWithText("Sample text").performScrollTo().performTextInput("x12")
                compose.onNodeWithText("Analyze sample").performScrollTo().performClick()
                compose.waitUntil(20000){!run.active&&run.status.startsWith("Completed")}
                compose.onNodeWithText("[1, 3)  12").performScrollTo().assertIsDisplayed()
                run.detach()
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun actualLocalWebPreviewExecutesExplicitlyEnabledScripts(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-local-web").toFile()
        val prefs=context.getSharedPreferences("advanced-local-web-fixture",Context.MODE_PRIVATE)
        val id=UUID.randomUUID().toString()
        ChatPermissions(AccessLevel.FULL).save(prefs,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("index.html","""<!doctype html><html><head><title>Initial fixture</title></head><body><button>Local</button><script src="fixture.js"></script></body></html>""")
                storage.writeText("fixture.js","document.title='Verified local fixture';")
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                run.latest={ChatAccess(null,root.path,{error("Unexpected online action")},{},shelf=run.shelf)}
                compose.setContent{
                    AstraCodeTheme{
                        val scope=rememberCoroutineScope()
                        val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.advancedPreviewPanel(true)}
                        run.gate.pending?.let{ReviewTool(it)}
                    }
                }
                compose.onNodeWithText("Open local preview").performScrollTo().performClick()
                compose.waitUntil(20000){!run.active&&run.status.startsWith("Completed")}
                compose.waitUntil(15000){compose.onAllNodesWithText("Loaded · index.html").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("advanced-preview-render").assertExists()
                compose.onNodeWithText("Enable local scripts").performScrollTo().performClick()
                compose.onNodeWithText("Enable scripts",substring=false).performClick()
                compose.waitUntil(20000){!run.active&&run.status.startsWith("Completed")}
                compose.waitUntil(15000){compose.onAllNodesWithText("Loaded · index.html").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Evaluate expression").performScrollTo().performClick()
                compose.waitUntil(10000){compose.onAllNodesWithText("Verified local fixture",substring=true).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Inspect rendered DOM").performScrollTo().performClick()
                compose.waitUntil(10000){compose.onAllNodesWithText("BUTTON",substring=true).fetchSemanticsNodes().isNotEmpty()}
                assertEquals("document.title='Verified local fixture';",storage.readText("fixture.js").text)
                run.detach()
            }
        }finally{root.deleteRecursively()}
    }
}
