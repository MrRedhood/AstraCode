package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.Test

class BuiltAppPreviewUiTest {
    private val compose = createComposeRule()
    private var fixtureRoot: File? = null
    private var fixtureStorage: FileManagementSystem? = null
    private var reviewAtDestruction: Pair<File,File>? = null
    // Keep the real workspace alive through the Compose rule's Activity
    // destruction, then verify the still-open preview's owned file was released.
    private val cleanup=object : ExternalResource(){
        override fun after() {
            try {
                reviewAtDestruction?.let { (staged, source) ->
                    assertTrue("Activity destruction releases the open review",!staged.exists()&&source.isFile)
                }
            } finally {
                fixtureStorage?.close()
                fixtureRoot?.deleteRecursively()
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(cleanup).around(compose)

    @Test fun userCanSelectBuildAndReviewPackageBeforeInstalling() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val root = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(),"build-ui").toFile()
        fixtureRoot=root
        val apk = root.resolve("app/build/outputs/apk/debug/demo-debug.apk")
        apk.parentFile!!.mkdirs()
        val fixture = instrumentation.context
        File(fixture.applicationInfo.sourceDir).copyTo(apk)
        val storage=FileManagementSystem(root.toPath())
        fixtureStorage=storage
        val mounted=mutableStateOf(true)
        val cache=File(instrumentation.targetContext.cacheDir,"preview-apks")
        val earlier=cache.listFiles().orEmpty().toSet()
        compose.setContent {
            AstraCodeTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if(mounted.value) BuiltAppPreview(storage,null)
                }
            }
        }
        fun reviewBuild(): File {
            compose.onNodeWithText("Install and launch").assertDoesNotExist()
            compose.onNodeWithTag("preview-built-app").performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithText(apk.name).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(apk.name).performScrollTo().performClick()
            compose.waitUntil(30000) { compose.onAllNodesWithText("Install and launch").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(fixture.packageName,substring = true).assertExists()
            compose.onNodeWithText("Version code", substring = true).assertExists()
            compose.onNodeWithText("Matches the visible installed signing certificate", substring = true).assertExists()
            compose.onNodeWithText("Install and launch").performScrollTo().assertIsEnabled()
            compose.onNodeWithText("Launch build").assertIsEnabled()
            compose.onNodeWithText("Export APK review").performScrollTo().assertIsEnabled()
            val staged=cache.listFiles().orEmpty().filter { it !in earlier && it.name.startsWith("preview-") }
            assertEquals("A review owns exactly one staged APK",1,staged.size)
            return staged.single()
        }
        val first=reviewBuild()
        // Exercise the user's ordinary close/reopen path and verify
        // the selected review, not the source APK, is discarded.
        compose.runOnIdle { mounted.value=false }
        compose.waitForIdle()
        compose.onNodeWithTag("preview-built-app").assertDoesNotExist()
        assertTrue("Closed preview releases its exact staged APK",!first.exists()&&apk.isFile)
        compose.runOnIdle { mounted.value=true }
        compose.onNodeWithTag("preview-built-app").performScrollTo().assertIsDisplayed()
        val second=reviewBuild()
        // The Compose rule destroys the Activity with this review
        // still visible; cleanup is outside that rule's lifetime.
        reviewAtDestruction=second to apk
    }
}
