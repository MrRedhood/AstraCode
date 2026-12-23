package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class CrashErrorCardUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun crashFrameOpensOnlyKnownSourceWithLocalSuggestion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"crash-card").toFile()
        root.resolve("src").mkdirs()
        root.resolve("src/Demo.kt").writeText("val example = 1\n")
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val id = UUID.randomUUID().toString()
                val run = DevelopmentRun(context,id,storage,context.getSharedPreferences("crash-card-fixture",Context.MODE_PRIVATE),
                    ExtensionShelf(context,id),Mutex()).apply { loaded = true }
                var opened: Pair<String,Int>? = null
                val access = ChatAccess(null,root.path,{ error("unexpected execution") },{},jump = { path,line -> opened = path to line })
                compose.setContent {
                    AstraCodeTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) { PackageInspector(run,access) }
                    }
                }
                compose.onNodeWithText("Paste stack trace").performScrollTo().performTextReplacement(
                    "java.lang.NullPointerException\n at demo.Main.run(Demo.kt:4)\n at other.run(Unknown.kt:3)")
                compose.onNodeWithText("Locate source frames").performScrollTo().performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("src/Demo.kt").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("src/Demo.kt").performScrollTo().performClick()
                compose.runOnIdle { assertEquals("src/Demo.kt" to 4,opened) }
                compose.onNodeWithText("Suggested check:",substring=true).assertExists()
                compose.onNodeWithText("Unknown.kt",substring=false).assertDoesNotExist()
            }
        } finally { root.deleteRecursively() }
    }
}
