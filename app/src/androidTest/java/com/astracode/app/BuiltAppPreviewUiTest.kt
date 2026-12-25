package com.astracode.app

import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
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
import java.io.RandomAccessFile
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
    @Test fun changedStagedBytesCannotReachInstallerWithoutAnotherReview() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val root=Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(),"changed-apk-review").toFile()
        fixtureRoot=root
        val apk=root.resolve("app/build/outputs/apk/debug/changed-debug.apk")
        apk.parentFile!!.mkdirs()
        File(instrumentation.context.applicationInfo.sourceDir).copyTo(apk)
        val storage=FileManagementSystem(root.toPath())
        fixtureStorage=storage
        val cache=File(instrumentation.targetContext.cacheDir,"preview-apks")
        val earlier=cache.listFiles().orEmpty().toSet()
        val sourceDigest=kotlinx.coroutines.runBlocking{apk.inputStream().use{digestStream(it)}}
        // Block Android's external activities if a regression attempts to
        // launch them; this fixture never actually installs or changes settings.
        val installer=instrumentation.addMonitor(IntentFilter(Intent.ACTION_INSTALL_PACKAGE).apply{addDataScheme("content")},null,true)
        val settings=instrumentation.addMonitor(IntentFilter(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply{addDataScheme("package")},null,true)
        try {
            compose.setContent{
                AstraCodeTheme { Column(Modifier.verticalScroll(rememberScrollState())) { BuiltAppPreview(storage,null) } }
            }
            compose.onNodeWithTag("preview-built-app").performClick()
            compose.waitUntil(15000){compose.onAllNodesWithText(apk.name).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText(apk.name).performScrollTo().performClick()
            compose.waitUntil(30000){compose.onAllNodesWithText("Install and launch").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Install and launch").assertIsEnabled()
            val stage=cache.listFiles().orEmpty().single{it !in earlier&&it.name.startsWith("preview-")}
            val length=stage.length()
            val stamp=stage.lastModified()
            // Preserve length and modification time: only hashing the reviewed
            // bytes will catch the one-byte replacement.
            RandomAccessFile(stage,"rw").use{file->
                val offset=16L
                file.seek(offset);val original=file.read()
                check(original>=0)
                file.seek(offset);file.write(original xor 1)
            }
            assertTrue(stage.setLastModified(stamp))
            assertEquals(length,stage.length())
            assertEquals(stamp,stage.lastModified())
            assertEquals(sourceDigest,kotlinx.coroutines.runBlocking{apk.inputStream().use{digestStream(it)}})
            compose.onNodeWithText("Install and launch").performScrollTo().assertIsEnabled().performClick()
            compose.waitUntil(30000){compose.onAllNodesWithText("Reviewed APK changed or is missing.",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Install and launch").assertDoesNotExist()
            compose.onNodeWithText("Export APK review").assertDoesNotExist()
            assertTrue("The changed review is discarded, not the source artifact",!stage.exists()&&apk.isFile)
            assertEquals(sourceDigest,kotlinx.coroutines.runBlocking{apk.inputStream().use{digestStream(it)}})
            assertEquals(0,installer.hits)
            assertEquals(0,settings.hits)
            // Select the unchanged source again. Only a new exact review restores
            // the install controls; never execute installation in this test.
            compose.onNodeWithText(apk.name).performScrollTo().performClick()
            compose.waitUntil(30000){compose.onAllNodesWithText("Install and launch").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Install and launch").performScrollTo().assertIsEnabled()
            val staged=cache.listFiles().orEmpty().single{it !in earlier&&it.name.startsWith("preview-")}
            // A replacement can even have identical content while belonging
            // to a different inode. Do not grant it or delete that foreign file.
            val moved=File(root,"displaced-preview.apk")
            Files.move(staged.toPath(),moved.toPath())
            apk.copyTo(staged)
            try {
                compose.onNodeWithText("Install and launch").performScrollTo().assertIsEnabled().performClick()
                compose.waitUntil(30000){compose.onAllNodesWithText("Reviewed APK changed or is missing.",substring=true).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithText("Install and launch").assertDoesNotExist()
                assertTrue(staged.isFile&&moved.isFile&&apk.isFile)
                assertEquals(sourceDigest,kotlinx.coroutines.runBlocking{staged.inputStream().use{digestStream(it)}})
                assertEquals(0,installer.hits)
                assertEquals(0,settings.hits)
            } finally {
                // The replacement is owned by this test, never by the preview.
                staged.delete()
            }
        } finally {
            instrumentation.removeMonitor(installer);instrumentation.removeMonitor(settings)
        }
    }
}
