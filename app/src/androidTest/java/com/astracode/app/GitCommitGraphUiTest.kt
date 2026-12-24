package com.astracode.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
                val showSourceControl = mutableStateOf(true)
                compose.setContent {
                    AstraCodeTheme {
                        if (showSourceControl.value) Column(Modifier.verticalScroll(rememberScrollState())) {
                            SourceControl(storage,false)
                        }
                    }
                }
                try {
                    compose.waitUntil(10_000) { compose.onAllNodesWithText("Commit graph").fetchSemanticsNodes().isNotEmpty() }
                    compose.onNodeWithText("Commit graph").performScrollTo().performClick()
                    compose.waitUntil(10_000) { compose.onAllNodesWithText("Offline first commit").fetchSemanticsNodes().isNotEmpty() }
                    compose.onNodeWithTag("git-graph-" + id.take(8)).performClick()
                    compose.waitUntil(10_000) { compose.onAllNodesWithText("ADD · Base.kt").fetchSemanticsNodes().isNotEmpty() }
                    compose.onNodeWithText("ADD · Base.kt").assertIsDisplayed()
                    compose.onNodeWithText("Close").performClick()
                    compose.onNodeWithText("ADD · Base.kt").assertDoesNotExist()
                } finally {
                    compose.runOnIdle { showSourceControl.value = false }
                    compose.waitForIdle()
                }
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun gitProHooksAreAnIndependentRealLocalControl(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"git-pro-local-ui").toFile()
        try{
            val git=WorkspaceGit(root);git.initialize()
            val hooks=GitProHooks(context,root)
            hooks.set(true,true)
            val file=java.io.File(root,"Demo.kt")
            file.writeText("class Demo \n");git.stage("Demo.kt")
            org.junit.Assert.assertTrue(runCatching{hooks.beforeCommit(git,git.summary())}.isFailure)
            file.writeText("class Demo\n");git.stage("Demo.kt")
            val state=git.summary()
            hooks.beforeCommit(git,state)
            val id=git.commit(state,"Fixture","fixture@example.invalid","Hook checked")
            org.junit.Assert.assertTrue(hooks.afterCommit(id))
            org.junit.Assert.assertTrue(hooks.lastReceipt().startsWith(id))
            FileManagementSystem(root.toPath()).use{storage->
                val visible=mutableStateOf(true)
                compose.setContent{
                    AstraCodeTheme {
                        if(visible.value)Column(Modifier.verticalScroll(rememberScrollState())){
                            SourceControl(storage,false)
                        }
                    }
                }
                try{
                    compose.onNodeWithText("Git Pro").performScrollTo().performClick()
                    compose.onNodeWithTag("git-pro-hooks").performScrollTo().performClick()
                    compose.onNodeWithText("Local commit hooks").performScrollTo().assertIsDisplayed()
                    compose.onNodeWithTag("git-pro-hook-save").performScrollTo().performClick()
                    compose.onNodeWithText("Commit policies saved.").performScrollTo().assertIsDisplayed()
                }finally{compose.runOnIdle{visible.value=false};compose.waitForIdle()}
            }
        }finally{root.deleteRecursively()}
    }
}
