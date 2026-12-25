package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.buildengine.BuildDiagnostic
import com.astracode.buildengine.BuildDiagnosticSeverity
import com.astracode.buildengine.BuildDiagnosticParser
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BuildProblemsFilterUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun androidResourceLinkerOutputOpensExactSourceRangeStart(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"resource-diagnostic-").toFile()
        try{
            val path="app/src/main/res/layout/main.xml"
            val file=File(root,path).apply{parentFile!!.mkdirs();writeText("<View/>")}
            val issues=BuildDiagnosticParser().parse(
                "ERROR: ${file.absolutePath}:3:2-5:6: AAPT: error: resource drawable/missing not found.\n"+
                    "ERROR: app-mergeDebugResources-1:/values/values.xml:42: AAPT: error: virtual location.", root)
            assertEquals(1,issues.size)
            var chosen=""
            compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
                BuildProblems(issues){chosen=it.path+":"+it.line+":"+it.column}
            }}}
            compose.onNodeWithTag("build-problem-"+path+":3:2").performScrollTo().assertHasClickAction().performClick()
            compose.runOnIdle{assertEquals(path+":3:2",chosen)}
        }finally{root.deleteRecursively()}
    }
    @Test fun manifestMergerErrorOpensSourceAndPreparesOnlyItsBoundedDetail(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"manifest-diagnostic-").toFile()
        try{
            val path="app/src/main/AndroidManifest.xml"
            val file=File(root,path).apply{parentFile!!.mkdirs();writeText("<manifest/>")}
            val issues=BuildDiagnosticParser().parse(
                "${file.absolutePath}:7:9-16:20 Error:\n"+
                    "\tThe activity requires an explicit android:exported value.\n"+
                    "\tAdditional raw log detail.\n"+
                    "app-mergeDebugManifest-1:/AndroidManifest.xml:42:1 Error: virtual location.",root)
            assertEquals(1,issues.size)
            assertEquals(BuildDiagnosticSeverity.ERROR,issues.single().severity)
            var chosen=""
            compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
                BuildProblems(issues){chosen=it.path+":"+it.line+":"+it.column}
            }}}
            compose.onNodeWithTag("build-problem-"+path+":7:9").performScrollTo().assertHasClickAction().performClick()
            compose.runOnIdle{assertEquals(path+":7:9",chosen)}
            val prompt=requireNotNull(compactBuildRepairBrief(listOf(":app:assembleDebug"),issues))
            assertTrue(prompt.contains(path+":7:9"))
            assertTrue(prompt.contains("explicit android:exported value"))
            assertFalse(prompt.contains("Additional raw log detail"))
            assertFalse(prompt.contains("virtual location"))
            assertFalse(prompt.contains(file.absolutePath))
        }finally{root.deleteRecursively()}
    }
    @Test fun actualParsedProblemsFilterAndOpenExactSource(){
        fun issue(path:String,severity:BuildDiagnosticSeverity,message:String)=BuildDiagnostic(path,7,3,severity,message,"raw-source")
        val issues=listOf(issue("src/Main.kt",BuildDiagnosticSeverity.ERROR,"Unresolved reference"),issue("src/Other.kt",BuildDiagnosticSeverity.ERROR,"Type mismatch"),
            issue("src/Main.kt",BuildDiagnosticSeverity.WARNING,"Deprecated"),issue("src/App.java",BuildDiagnosticSeverity.INFO,"Info"))
        var chosen=""
        compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
            BuildProblems(issues){chosen=it.path+":"+it.line+":"+it.column}
        }}}
        compose.onNodeWithTag("build-problems-open").performScrollTo().performClick()
        compose.onNodeWithTag("build-problems-filter-ERROR").performScrollTo().performClick()
        compose.onNodeWithTag("build-problems-search").performTextInput("Main")
        compose.onNodeWithTag("build-problems-count").assertTextContains("1 matching / 4 parsed")
        compose.onNodeWithTag("build-filtered-problem-src/Main.kt:7:3").assertHasClickAction().performClick()
        compose.runOnIdle{assertEquals("src/Main.kt:7:3",chosen)}
        assertFalse(copyableBuildProblemSummary(issues).contains("raw-source"))
    }
}
