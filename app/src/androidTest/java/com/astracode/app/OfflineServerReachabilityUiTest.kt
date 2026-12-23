package com.astracode.app

import android.content.Context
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
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class OfflineServerReachabilityUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun servicesPageOpensOfflineServerControls(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"server-reach").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("server-reach",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected tool call")},{},shelf=run.shelf)
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Workbench(run,rememberCoroutineScope(),access){}}}}
                compose.onNodeWithText("Services").performScrollTo().performClick()
                compose.onNodeWithText("Local servers").performScrollTo().performClick()
                compose.onNodeWithText("Review and start local services").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("pocket-runtime-mode").performScrollTo().assertIsEnabled().performClick()
                compose.waitUntil(timeoutMillis=10_000){runCatching{compose.onNodeWithTag("pocket-runtime-mode").assertIsSelected();compose.onNodeWithTag("pocket-runtime-content").assertExists()}.isSuccess}
                compose.onNodeWithText("Review and run saved runtime server").performScrollTo().assertIsDisplayed()
            }
        }finally{root.deleteRecursively()}
    }
}
