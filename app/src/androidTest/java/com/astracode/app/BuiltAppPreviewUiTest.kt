package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import java.io.File
import java.nio.file.Files
import org.junit.Rule
import org.junit.Test

class BuiltAppPreviewUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun userCanSelectBuildAndReviewPackageBeforeInstalling() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val root = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(),"build-ui").toFile()
        try {
            val apk = root.resolve("app/build/outputs/apk/debug/demo-debug.apk")
            apk.parentFile!!.mkdirs()
            val fixture = instrumentation.context
            File(fixture.applicationInfo.sourceDir).copyTo(apk)
            FileManagementSystem(root.toPath()).use { storage ->
                compose.setContent {
                    AstraCodeTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            BuiltAppPreview(storage,null)
                        }
                    }
                }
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
            }
        } finally { root.deleteRecursively() }
    }
}
