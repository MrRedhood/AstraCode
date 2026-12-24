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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class HybridParallelQueueUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualQueuePanelSelectsRemoteOnlyJobsForParallelReview(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"parallel-queue-ui").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val id=UUID.randomUUID().toString()
                val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("parallel-queue-ui",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val config=mapOf("compile" to "sh gradlew assembleDebug","verify" to "sh gradlew test","output" to "app/build/outputs/apk/debug/app-debug.apk")
                val workers=listOf(BuildWorkerDestination("dev@east.invalid","","docker"),BuildWorkerDestination("dev@west.invalid","","docker"))
                val a="000000000001";val b="000000000002"
                runBlocking{run.saveHybridQueue(listOf(a,b).map{job->HybridBuildTask(job,DevProfile.NATIVE,config,workers,"a".repeat(64),true)})}
                val access=ChatAccess(null,root.path,{error("Unexpected tool call")},{},shelf=run.shelf)
                compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Workbench(run,rememberCoroutineScope(),access){}}}}
                compose.onNodeWithTag("workbench-category-builds").performScrollTo().performClick()
                compose.onNodeWithTag("workbench-open-workers").performScrollTo().performClick()
                compose.onNodeWithText("Distributed build workers & hybrid queue").performScrollTo().performClick()
                val action=compose.onNodeWithText("Review and run selected parallel remote builds")
                action.performScrollTo().assertIsNotEnabled()
                compose.waitUntil(timeoutMillis=10000){compose.onAllNodesWithText("Select parallel "+a).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Select parallel "+a).performScrollTo().performClick()
                compose.onNodeWithText("Select parallel "+b).performScrollTo().performClick()
                action.performScrollTo().assertIsEnabled()
            }
        }finally{root.deleteRecursively()}
    }
}
