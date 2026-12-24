package com.astracode.app

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID

class AdvancedAssetsArchitectUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun realWorkbenchProvidesFocusedAssetAndArchitecturePanels(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-assets-architect").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("asset-architect-test",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected external call")},{},shelf=run.shelf)
                run.latest={access}
                run.prefs.edit().putBoolean("chat-plan-$id",true).commit()
                assertTrue(runCatching{run.requireAssetArchitectEdit()}.isFailure)
                run.prefs.edit().putBoolean("chat-plan-$id",false).commit()
                run.requireAssetArchitectEdit()
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Workbench(run,rememberCoroutineScope(),access){}}}}
                compose.onNodeWithTag("workbench-open-assets").performScrollTo().performClick()
                compose.onNodeWithText("AstraAssets · Offline asset studio").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("advanced-artwork-preview").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Image lab").performScrollTo().performClick()
                compose.onNodeWithText("Inspect interrupted image exports").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Palette").performScrollTo().performClick()
                compose.onNodeWithText("Gradient").performScrollTo().performClick()
                compose.onNodeWithTag("advanced-gradient-preview").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("References").performScrollTo().performClick()
                compose.onNodeWithText("Run offline unused-resource lint").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("workbench-back-directory").performScrollTo().performClick()
                compose.onNodeWithTag("workbench-open-architect").performScrollTo().performClick()
                compose.onNodeWithText("AstraArchitect · Architecture studio").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Scan saved architecture sources").assertExists()
                compose.onNodeWithTag("advanced-artwork-preview").assertDoesNotExist()
            }
        }finally{root.deleteRecursively()}
    }
    @Test fun realAndroidDecodesAndReencodesBoundedImages(){
        val bitmap=Bitmap.createBitmap(48,24,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.GREEN)
        val bytes=ByteArrayOutputStream().also{assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,90,it))}.toByteArray()
        bitmap.recycle()
        val decoded=decodeAdvancedRaster(bytes)
        assertEquals(48,decoded.width)
        assertEquals(24,decoded.height)
        assertEquals(android.graphics.Color.GREEN,decoded.getPixel(1,1))
        val jpg=advancedRasterConvert(decoded,"jpg",80,32)
        val converted=decodeAdvancedRaster(jpg)
        assertEquals(32,converted.width)
        assertEquals(16,converted.height)
        converted.recycle()
        decoded.recycle()
        assertTrue(runCatching{decodeAdvancedRaster(byteArrayOf(1,2,3,4))}.isFailure)
    }
}
