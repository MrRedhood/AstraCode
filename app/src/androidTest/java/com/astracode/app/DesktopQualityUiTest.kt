package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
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
import java.util.concurrent.atomic.AtomicReference

class DesktopQualityUiTest{
    @get:Rule val compose=createComposeRule()
    private val context get()=ApplicationProvider.getApplicationContext<Context>()

    @Test fun reportPickerEnforcesOfflineAuthorityAndReleasesOnlineLease(){
        val network=com.astracode.connectors.AstraOfflineNetwork
        val previous=network.enabled
        val local=android.net.Uri.parse("content://com.android.externalstorage.documents/document/fixture.xml")
        val unknown=android.net.Uri.parse("content://example.remote.files/document/fixture.xml")
        val bytes="<testsuite><testcase name='fixture'/></testsuite>".toByteArray()
        try{
            network.setOffline(context,true)
            kotlinx.coroutines.runBlocking{
                var opened=false
                val denied=runCatching{readPickedTestReport(unknown){opened=true;bytes.inputStream()}}.exceptionOrNull()
                assertTrue(denied is com.astracode.connectors.AstraOfflineException);assertFalse(opened)
                val parsed=readPickedTestReport(local){opened=true;bytes.inputStream()}
                assertTrue(opened);assertEquals(1,parsed.cases.size)
            }
            network.setOffline(context,false)
            val before=network.activeExternalCount
            kotlinx.coroutines.runBlocking{
                val parsed=readPickedTestReport(unknown){
                    assertEquals(before+1,network.activeExternalCount)
                    bytes.inputStream() // fixture only: no cloud/network provider contacted
                }
                assertEquals(1,parsed.cases.size)
                assertEquals(before,network.activeExternalCount)
                assertTrue(runCatching{readPickedTestReport(unknown){error("Fixture read failed")}}.isFailure)
                assertEquals(before,network.activeExternalCount)
            }
        }finally{network.setOffline(context,previous)}
    }

    @Test fun actualJUnitEvidenceSourceNavigationAndPrivateComparison(){
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"junit-evidence").toFile()
        val prefs=context.getSharedPreferences("junit-evidence-fixture",Context.MODE_PRIVATE)
        val id=UUID.randomUUID().toString()
        ChatPermissions(AccessLevel.FULL).save(prefs,id)
        val reportPath="app/build/test-results/testDebugUnitTest/TEST-demo.CalcTest.xml"
        val sourcePath="app/src/test/java/demo/CalcTest.kt"
        val source="package demo\nclass CalcTest {\n@Test fun fails() {}\n}\n"
        val reportBefore="""<testsuite name="demo"><testcase classname="demo.CalcTest" name="fails" file="app/src/test/java/demo/CalcTest.kt" line="3" time="0.12"><failure>Expected result</failure></testcase></testsuite>"""
        val reportAfter="""<testsuite name="demo"><testcase classname="demo.CalcTest" name="fails" file="app/src/test/java/demo/CalcTest.kt" line="3" time="0.10"/></testsuite>"""
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("app/build.gradle.kts","plugins { id(\"com.android.application\") }")
                storage.writeText(sourcePath,source)
                storage.writeText(reportPath,reportBefore)
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val jump=AtomicReference<Pair<String,Int>?>()
                val access=ChatAccess(null,root.path,{error("Unexpected command or provider access")},{},shelf=run.shelf,jump={path,line->jump.set(path to line)})
                run.latest={access}
                compose.setContent{
                    AstraCodeTheme{
                        val scope=rememberCoroutineScope();val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.testEvidencePanel(access)}
                        run.gate.pending?.let{ReviewTool(it)}
                    }
                }
                compose.onNodeWithText("Find local test report files").performScrollTo().assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Find local test report files"}
                compose.onNodeWithText(reportPath).performScrollTo().assertIsDisplayed().performClick()
                compose.onNodeWithText("Open saved test report").performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Open saved test report"}
                compose.onNodeWithTag("test-evidence-filter-failed").performScrollTo().performClick()
                compose.onNodeWithTag("test-evidence-case-0").performScrollTo().assertIsDisplayed().performClick()
                compose.onNodeWithText("Find matching saved test source").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Find matching saved test source"}
                compose.onNodeWithText(sourcePath,substring=false).assertExists()
                compose.onNodeWithText("Inspect source location").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Inspect source location"}
                compose.onNodeWithText("▶ 3:",substring=true).performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Open verified current source").performScrollTo().assertIsEnabled().performClick()
                compose.waitUntil(8000){jump.get()==(sourcePath to 3)}
                compose.onNodeWithText("Save current report summary").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(10000){compose.onAllNodesWithText("Save local test outcome summary?").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Save summary",substring=false).assertIsDisplayed().performClick()
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Save current report summary"}
                val records=run.records.read(testEvidenceHistorySlot)
                assertEquals(1,decodeTestEvidenceHistory(records).size)
                assertFalse(records.toString().contains("Expected result"));assertFalse(records.toString().contains("demo.CalcTest"))
                storage.writeText(reportPath,reportAfter)
                compose.onNodeWithText("Open saved test report").performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Open saved test report"}
                compose.onNodeWithText("Failed → Passed",substring=false).performScrollTo().assertIsDisplayed()
                run.records.save(testEvidenceHistorySlot,emptyMap())
                run.detach()
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun realWorkspaceCorrectionRequiresReviewAndLeavesScopedUndo(){
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"workspace-problems").toFile()
        val prefs=context.getSharedPreferences("workspace-problems-fixture",Context.MODE_PRIVATE)
        val id=UUID.randomUUID().toString()
        ChatPermissions(AccessLevel.FULL).save(prefs,id)
        val original="{\"value\":1,}"
        val fixed="{\"value\":1}"
        val rules=ProjectAiRuleMemory(context,id)
        rules.save(ProjectAiRules(protectedPaths=listOf("protected.json")))
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("fixture.json",original);storage.writeText("protected.json",original)
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected command or model action")},{},shelf=run.shelf)
                run.latest={access}
                compose.setContent{
                    AstraCodeTheme{
                        val scope=rememberCoroutineScope();val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.workspaceProblemsPanel(access)}
                        run.gate.pending?.let{ReviewTool(it)}
                    }
                }
                compose.onNodeWithText("Scan saved workspace problems").performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Scan saved workspace problems"}
                compose.onNodeWithTag("workspace-problem-row-0").performScrollTo().assertIsDisplayed().performClick()
                compose.onNodeWithText("Preview deterministic correction").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Preview deterministic correction"}
                assertEquals(original,storage.readTextFresh("fixture.json").text)
                compose.onNodeWithText("Review and apply correction").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(10000){compose.onAllNodesWithText("Apply exact reviewed correction?").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Apply correction",substring=false).assertIsDisplayed().performClick()
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Review and apply correction"}
                assertEquals(fixed,storage.readTextFresh("fixture.json").text)
                assertEquals(original,run.records.read("checkpoint")["fixture.json"])
                assertEquals("fixture.json",run.records.read("checkpoint")["@paths"])
                assertTrue(run.records.read("pending").isEmpty())
                compose.onNodeWithText("No supported local findings in this file.",substring=true).performScrollTo().assertIsDisplayed()
                // The rescan/list now contains the remaining protected finding only.
                compose.onNodeWithTag("workspace-problem-row-0").performScrollTo().assertIsDisplayed().performClick()
                compose.onNodeWithText("Preview deterministic correction").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Preview deterministic correction"}
                compose.onNodeWithText("Review and apply correction").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(10000){compose.onAllNodesWithText("Apply exact reviewed correction?").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Apply correction",substring=false).assertIsDisplayed().performClick()
                compose.waitUntil(20000){!run.active&&run.status.startsWith("Stopped ·")}
                assertEquals(original,storage.readTextFresh("protected.json").text)
                assertEquals("fixture.json",run.records.read("checkpoint")["@paths"])
                assertTrue(run.records.read("pending").isEmpty())
                run.detach()
            }
        }finally{rules.save(ProjectAiRules());root.deleteRecursively()}
    }

    @Test fun actualBreakpointPresetWorksWithoutAttachingOrNetwork(){
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"debug-preset-ui").toFile()
        val prefs=context.getSharedPreferences("debug-preset-ui-fixture",Context.MODE_PRIVATE)
        val id=UUID.randomUUID().toString()
        ChatPermissions(AccessLevel.FULL).save(prefs,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                run.latest={ChatAccess(null,root.path,{error("No debugger connection should occur")},{},shelf=run.shelf)}
                compose.setContent{
                    AstraCodeTheme{
                        val scope=rememberCoroutineScope();val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.visualDebuggerPanel("emulator-5554","demo.app",false)}
                        run.gate.pending?.let{ReviewTool(it)}
                    }
                }
                compose.onNodeWithTag("debug-preset-class").performScrollTo().performTextInput("demo.Worker")
                compose.onNodeWithTag("debug-preset-line").performScrollTo().performTextInput("10")
                compose.onNodeWithText("Save breakpoint preset").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Save breakpoint preset"}
                val preset=decodeDebugBreakpointPresets(run.records.read(debugBreakpointPresetsSlot)).single()
                assertEquals("demo.Worker",preset.binaryClass);assertEquals(10,preset.line)
                compose.onNodeWithTag("debug-preset-class").performScrollTo().performTextReplacement("demo.Other")
                compose.onNodeWithText("demo.Worker:10",substring=false).performScrollTo().assertIsDisplayed().performClick()
                compose.onNodeWithTag("debug-preset-class").performScrollTo().assertTextContains("demo.Worker")
                compose.onNodeWithContentDescription("Remove breakpoint preset").performScrollTo().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(10000){compose.onAllNodesWithText("Remove saved breakpoint preset?").fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Remove preset",substring=false).assertIsDisplayed().performClick()
                compose.waitUntil(20000){!run.active&&run.status=="Completed · Remove breakpoint preset"}
                assertTrue(run.records.read(debugBreakpointPresetsSlot).isEmpty())
                run.detach()
            }
        }finally{root.deleteRecursively()}
    }
}
