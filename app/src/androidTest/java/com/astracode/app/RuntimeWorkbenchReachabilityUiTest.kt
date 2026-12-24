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

class RuntimeWorkbenchReachabilityUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualBuildWorkbenchReachesRuntimePanelsWithoutExecutingTools(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"runtime-reach").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("runtime-reach",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess(null,root.path,{error("Unexpected tool call")},{},shelf=run.shelf)
                compose.setContent{
                    AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Workbench(run,rememberCoroutineScope(),access){}}}
                }
                compose.onNodeWithTag("workbench-category-builds").performScrollTo().performClick()
                val stations=linkedMapOf(
                    "runtime" to listOf("Offline development packs" to "Close offline packs","Project isolated Linux environment" to "Close isolated Linux environment","Shared verified dependency pool" to "Close shared Python dependencies"),
                    "resources" to listOf("Device resource dashboard" to "Hide device resource dashboard"),
                    "engine" to listOf("Pocket offline build engine & scheduler" to "Hide offline build queue","Local compiler & SDK manager" to "Hide local compiler & SDK manager","Dependency locks & npm cache" to "Hide dependency locks & npm cache")
                )
                stations.forEach{(station,panels)->
                    compose.onNodeWithTag("workbench-open-"+station).performScrollTo().performClick()
                    panels.forEach{(closed,opened)->
                        compose.onNodeWithText(closed).performScrollTo().assertIsDisplayed().performClick()
                        compose.onNodeWithText(opened).performScrollTo().assertIsDisplayed().performClick()
                    }
                    compose.onNodeWithTag("workbench-back-directory").performScrollTo().performClick()
                }
                compose.onNodeWithTag("workbench-legacy-builds").performScrollTo().performClick()
                compose.onNodeWithText("Development profile").performScrollTo().assertIsDisplayed()
            }
        }finally{root.deleteRecursively()}
    }
}
