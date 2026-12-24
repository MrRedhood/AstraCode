package com.astracode.app

import android.content.Context
import android.webkit.WebView
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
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

open class AdvancedPreviewEditorAndroidTest {
    @get:Rule val compose=createComposeRule()
    @Test fun editorByteTransactionAndRecoveryVerifyExactBytes(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"editorx-bin").toFile()
        val id=UUID.randomUUID().toString()
        val records=ProjectRecords(context,id)
        val rules=ProjectAiRuleMemory(context,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val before=byteArrayOf(1,2,3)
                val after=byteArrayOf(1,7,3)
                storage.writeBytes("fixture.bin",before)
                val edit=EditorXByteEdit("fixture.bin",before,after,false)
                rules.save(ProjectAiRules(protectedPaths=listOf("fixture.bin")))
                assertTrue(runCatching{applyEditorXBytes(storage,records,edit,rules)}.isFailure)
                assertArrayEquals(before,storage.readBytes("fixture.bin"))
                assertTrue(records.read(editorXByteJournal).isEmpty())
                rules.save(ProjectAiRules())
                applyEditorXBytes(storage,records,edit,rules)
                assertArrayEquals(after,EditorX.readBytes(storage,"fixture.bin"))
                assertTrue(records.read(editorXByteJournal).isEmpty())
                assertTrue(runCatching{applyEditorXBytes(storage,records,edit,rules)}.isFailure)
                val pending=edit.record()
                records.save(editorXByteJournal,pending)
                storage.writeBytes("fixture.bin",byteArrayOf(9,9,9))
                assertTrue(runCatching{recoverEditorXBytes(storage,records,pending,rules)}.isFailure)
                assertEquals(pending,records.read(editorXByteJournal))
                storage.writeBytes("fixture.bin",after)
                rules.save(ProjectAiRules(protectedPaths=listOf("fixture.bin")))
                assertTrue(runCatching{recoverEditorXBytes(storage,records,pending,rules)}.isFailure)
                assertArrayEquals(after,storage.readBytes("fixture.bin"))
                assertEquals(pending,records.read(editorXByteJournal))
                rules.save(ProjectAiRules())
                recoverEditorXBytes(storage,records,pending,rules)
                assertArrayEquals(before,storage.readBytes("fixture.bin"))
                assertTrue(records.read(editorXByteJournal).isEmpty())
            }
        }finally{records.save(editorXByteJournal,emptyMap());rules.save(ProjectAiRules());root.deleteRecursively()}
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
        assertTrue(runCatching{androidDrawablePreview(vector.replace("android:viewportWidth=\"24\"","android:viewportWidth=\"0.0000001\""),1f)}.isFailure)
        assertTrue(runCatching{androidDrawablePreview(vector.replace("M0,0","M1e99,0"),1f)}.isFailure)
        assertTrue(runCatching{androidDrawablePreview(vector.replace("M0,0","M999999,0"),1f)}.isFailure)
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
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.advancedPreviewPanel(true)}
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
                compose.onNodeWithText("Hindi title").performScrollTo().assertIsDisplayed()
                run.detach()
            }
        }finally{root.deleteRecursively()}
    }


    @Test fun regexEditorActualUserControlsInFocusedStation(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-editor-focus").toFile()
        val prefs=context.getSharedPreferences("advanced-editor-focus-fixture",Context.MODE_PRIVATE)
        val id=UUID.randomUUID().toString()
        ChatPermissions(AccessLevel.FULL).save(prefs,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                run.latest={ChatAccess(null,root.path,{error("Unexpected online action")},{},shelf=run.shelf)}
                compose.setContent{
                    AstraCodeTheme{
                        val scope=rememberCoroutineScope()
                        val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.advancedEditorXPanel(true)}
                    }
                }
                val chip=compose.onNodeWithTag("editor-x-tab-regex").performScrollTo().assertIsDisplayed()
                chip.performClick()
                compose.waitUntil(10000){compose.onAllNodesWithTag("editor-x-regex").fetchSemanticsNodes().isNotEmpty()}
                chip.assertIsSelected()
                compose.onNodeWithTag("editor-x-regex").performScrollTo().assertIsDisplayed().performTextInput("[0-9]+")
                compose.onNodeWithTag("editor-x-sample").performScrollTo().performTextInput("x12")
                compose.onNodeWithText("Analyze sample").performScrollTo().performClick()
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Analyze sample"}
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
                storage.writeText("index.html","""<!doctype html><html><head><title>Initial fixture</title></head><body><button>Local</button><input type="checkbox" id="fixture-check" checked><input type="checkbox" id="token" checked><input type="password" id="sample-password" value="sample"><select id="fixture-choice"><option>One</option><option selected>Two</option></select><script src="fixture.js"></script></body></html>""")
                storage.writeText("fixture.js","document.title='Verified local fixture';")
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val webView=AtomicReference<WebView?>()
                run.latest={ChatAccess(null,root.path,{error("Unexpected online action")},{},shelf=run.shelf)}
                compose.setContent{
                    AstraCodeTheme{
                        val scope=rememberCoroutineScope()
                        val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.advancedPreviewPanel(true){webView.set(it)}}
                        run.gate.pending?.let{ReviewTool(it)}
                    }
                }
                compose.onNodeWithText("Open local preview").performScrollTo().performClick()
                compose.waitUntil(20000){!run.active&&run.status.startsWith("Completed")}
                compose.waitUntil(15000){compose.onAllNodesWithText("Loaded · index.html").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("advanced-preview-render").assertExists()
                fun measuredWidth()=compose.runOnIdle{webView.get()?.let{(it.width/it.resources.displayMetrics.density).toInt()}?:0}
                assertTrue(kotlin.math.abs(measuredWidth()-390)<=2)
                compose.onNodeWithTag("advanced-viewport-tablet").performScrollTo().performClick()
                compose.waitUntil(10000){kotlin.math.abs(measuredWidth()-800)<=2}
                compose.waitUntil(15000){compose.onAllNodesWithText("Loaded · index.html").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("advanced-preview-enable-scripts").performScrollTo().assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(15000){compose.onAllNodesWithText("Enable trusted project JavaScript?",substring=false).fetchSemanticsNodes().size==1}
                compose.onNodeWithText("Enable scripts",substring=false).assertIsDisplayed().performClick()
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Enable local scripts"}
                compose.waitUntil(10000){compose.runOnIdle{webView.get()?.settings?.javaScriptEnabled==true}}
                compose.waitUntil(15000){compose.onAllNodesWithText("Loaded · index.html").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Evaluate expression").performScrollTo().performClick()
                compose.waitUntil(10000){compose.onAllNodesWithText("Verified local fixture",substring=true).fetchSemanticsNodes().isNotEmpty()}
                // A direct external write bypasses the storage change listener.
                // The loaded-resource fingerprint watcher must still refresh the page.
                root.resolve("fixture.js").writeText("document.title='Reloaded fixture from external edit';")
                compose.waitUntil(15000){compose.runOnIdle{webView.get()?.title=="Reloaded fixture from external edit"}}
                compose.waitUntil(15000){compose.onAllNodesWithText("Loaded · index.html").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Inspect rendered DOM").performScrollTo().performClick()
                compose.waitUntil(10000){compose.onAllNodesWithText("BUTTON",substring=true).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Inspect test controls").performScrollTo().performClick()
                compose.waitUntil(15000){!run.active&&run.status=="Completed · Inspect test controls"}
                compose.onNodeWithText("fixture-check").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("fixture-choice").assertExists()
                compose.onNodeWithText("token",substring=false).assertDoesNotExist()
                compose.onNodeWithText("sample-password",substring=false).assertDoesNotExist()
                compose.onNodeWithText("Save reviewed test state").performScrollTo().assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(15000){compose.onAllNodesWithText("Save local test state?",substring=false).fetchSemanticsNodes().size==1}
                compose.onNodeWithText("Save test state",substring=false).assertIsDisplayed().performClick()
                compose.waitUntil(15000){!run.active&&run.status=="Completed · Save reviewed test state"}
                val saved=PreviewFormState.decode(run.records.read(advancedPreviewFormSlot))
                assertNotNull(saved);assertEquals(2,saved!!.controls.size)
                compose.runOnIdle{requireNotNull(webView.get()).evaluateJavascript("document.getElementById('fixture-check').checked=false;document.getElementById('fixture-choice').selectedIndex=0;",null)}
                compose.onNodeWithText("Restore test state").performScrollTo().assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(15000){compose.onAllNodesWithText("Restore local test state?",substring=false).fetchSemanticsNodes().size==1}
                compose.onNodeWithText("Restore controls",substring=false).assertIsDisplayed().performClick()
                compose.waitUntil(15000){!run.active&&run.status=="Completed · Restore test state"}
                val verification=AtomicReference<String>()
                compose.runOnIdle{requireNotNull(webView.get()).evaluateJavascript("document.getElementById('fixture-check').checked+':'+document.getElementById('fixture-choice').selectedIndex"){verification.set(it)}}
                compose.waitUntil(5000){verification.get()=="\"true:1\""}
                assertEquals("document.title='Reloaded fixture from external edit';",storage.readTextFresh("fixture.js").text)
                run.records.save(advancedPreviewFormSlot,emptyMap())
                run.detach()
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun bundledConfigurationParsersActuallyRunOnAndroid(){
        assertTrue(EditorX.configValidate("YAML","app:\n  list:\n    - one\n    - two\n").let{it.supported&&it.findings.isEmpty()})
        assertTrue(EditorX.configValidate("YAML","entry: &x [1]\ncopy: *x").let{!it.supported&&it.findings.isNotEmpty()})
        assertTrue(EditorX.configValidate("YAML","key: a\nkey: b").findings.isNotEmpty())
        assertTrue(EditorX.configValidate("TOML","[app]\nversions = [1,2]\noptions = {enabled=true}").let{it.supported&&it.findings.isEmpty()})
        assertTrue(EditorX.configValidate("TOML","key = false\nkey = true").findings.isNotEmpty())
    }
}
