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

class OfflineDroidToolsUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualWorkbenchReachesDroidAndTests(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"droid-workbench").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("droid-reach",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected tool call")},{},shelf=run.shelf)
                run.latest={access}
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Workbench(run,rememberCoroutineScope(),access){}}}}
                compose.onNodeWithTag("workbench-open-droid").performScrollTo().performClick()
                compose.onNodeWithText("AstraDroid · Android source designer").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("workbench-back-directory").performScrollTo().performClick()
                compose.onNodeWithTag("workbench-open-debug").performScrollTo().performClick()
                compose.onNodeWithText("AstraDroid · Android source designer").assertDoesNotExist()
                compose.onNodeWithText("AstraDebug · Local test explorer").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Coverage viewer").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Controlled mutation testing").performScrollTo().assertIsDisplayed()
            }
        }finally{root.deleteRecursively()}
    }
    @Test fun actualSmaliPreviewKeepsSavedSourceUnchanged(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"smali-preview").toFile()
        val original=".class public Lexample/Main;\n.super Ljava/lang/Object;\n.method public value()I\n .locals 1\n const/4 v0, 0x1\n return v0\n.end method\n"
        val file=root.resolve("Main.smali");file.writeText(original)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("smali-preview",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected external call")},{},shelf=run.shelf)
                run.latest={access}
                compose.setContent{
                    AstraCodeTheme{
                        val scope=rememberCoroutineScope()
                        val bench=remember(run){Bench(run,scope)}
                        Column(Modifier.verticalScroll(rememberScrollState())){bench.offlineDroidSourcePanel(true)}
                    }
                }
                compose.onNodeWithText("Smali").performClick()
                compose.onNodeWithTag("droid-source-path").performTextInput("Main.smali")
                compose.onNodeWithText("Load Android source").performClick()
                compose.waitUntil(timeoutMillis=20000){!run.active&&run.status.startsWith("Completed")}
                compose.onNodeWithTag("droid-smali-source").performScrollTo().performTextReplacement(original.replace("0x1","0x2"))
                compose.onNodeWithText("Preview source change").performScrollTo().performClick()
                compose.waitUntil(timeoutMillis=20000){!run.active&&run.status=="Completed · Preview source change"}
                compose.onNodeWithText("+  const/4 v0, 0x2",substring=true).performScrollTo().assertIsDisplayed()
                assertEquals(original,file.readText())
                compose.onNodeWithText("Review and save Android source").assertExists()
                run.detach()
            }
        }finally{root.deleteRecursively()}
    }
    @Test fun realAndroidXmlSourceTransformersFailClosed(){
        val source="<resources><string name=\"title\">Old</string></resources>"
        val changed=droidEditResource(source,"string","title","a & b")
        assertEquals("a & b",droidResourceFields(changed).single().value)
        val manifest="<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\"><application/></manifest>"
        val result=droidEditManifest(manifest,"activity",".Main","add","")
        assertTrue(droidManifestFields(result).single().value.contains("exported=false"))
        assertTrue(runCatching{droidEditResource("<!DOCTYPE resources SYSTEM \"file:///secret\"><resources/>","string","x","y")}.isFailure)
        assertTrue(runCatching{droidEditResource("<resources xmlns:xi=\"http://www.w3.org/2001/XInclude\"/>","string","x","y")}.isFailure)
    }
}
