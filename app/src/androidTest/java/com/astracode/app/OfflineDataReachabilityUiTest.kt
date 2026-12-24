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

class OfflineDataReachabilityUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun servicesPageOpensLocalDataDesignerAndCreatesDraftTable(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"data-reach").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("data-reach",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected tool call")},{},shelf=run.shelf)
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Workbench(run,rememberCoroutineScope(),access){}}}}
                compose.onNodeWithTag("workbench-category-services").performScrollTo().performClick()
                compose.onNodeWithTag("workbench-open-data").performScrollTo().performClick()
                compose.onNodeWithText("Add column").performScrollTo().performClick()
                compose.onNodeWithText("Add table").performScrollTo().performClick()
                compose.onNodeWithText("Create reviewed local SQLite database").performScrollTo().assertIsDisplayed()
            }
        }finally{root.deleteRecursively()}
    }
}
