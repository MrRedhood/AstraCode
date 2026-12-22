package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.astracode.connectors.WorkspaceGit
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files

class GitCommitGraphUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sourceControlShowsLocalHistoryAndChangedFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"commit-graph-ui").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val git = WorkspaceGit(root)
                git.initialize()
                java.io.File(root,"Base.kt").writeText("class Base")
                git.stage("Base.kt")
                val id = git.commit(git.summary(),"Fixture","fixture@example.invalid","Offline first commit")
                compose.setContent {
                    AstraCodeTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) { SourceControl(storage,false) }
                    }
                }
                compose.waitUntil(10_000) { compose.onAllNodesWithText("Commit graph").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Commit graph").performScrollTo().performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("Offline first commit").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("git-graph-" + id.take(8)).performClick()
                compose.waitUntil(10_000) { compose.onAllNodesWithText("ADD · Base.kt").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("ADD · Base.kt").assertIsDisplayed()
            }
        } finally { root.deleteRecursively() }
    }
}
