package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.WorkspaceGit
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class GitProDesktopDeskUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun nativeDesktopGitDesksReviewActualRefChangesOrExplainMissingTool(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"git-pro-desktop-ui").toFile().canonicalFile
        val git=WorkspaceGit(root)
        val begins=AtomicInteger();val finishes=AtomicInteger()
        try{
            git.initialize()
            File(root,"base.txt").writeText("base\n");git.stage("base.txt")
            git.commit(git.summary(),"Fixture","fixture@example.invalid","Base")
            File(root,"later.txt").writeText("later\n");git.stage("later.txt")
            val head=git.commit(git.summary(),"Fixture","fixture@example.invalid","Later")
            File(root,".git/config").appendText("\n[user]\n\tname = Fixture\n\temail = fixture@example.invalid\n")
            val originalBranch=git.summary().branch
            val installed=runCatching{TermuxShell.get(context).installed("git")}.getOrDefault(false)
            FileManagementSystem(root.toPath()).use{storage->
                val visible=mutableStateOf(true)
                compose.setContent{
                    AstraCodeTheme{
                        if(visible.value)Column(Modifier.verticalScroll(rememberScrollState())){
                            SourceControl(storage,false,mutationGate=GitProMutationGate(
                                tryBegin={begins.incrementAndGet();true},finish={finishes.incrementAndGet()}))
                        }
                    }
                }
                fun click(tag:String){compose.onNodeWithTag(tag).performScrollTo().performClick()}
                fun await(tag:String){compose.waitUntil(25_000){runCatching{compose.onNodeWithTag(tag).assertIsEnabled()}.isSuccess}}
                fun notice(text:String){compose.waitUntil(20_000){compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}}
                try{
                    compose.onNodeWithText("Git Pro").performScrollTo().performClick()
                    click("git-pro-branches")
                    if(!installed){
                        // The emulator may not include the optional native Git toolchain.
                        // This is a verified prerequisite, not an invented successful operation.
                        notice("Local Branch Desk requires a compatible installed Git executable.")
                        click("git-pro-tags");notice("Release Tag Desk requires a compatible installed Git executable.")
                        click("git-pro-transfer");notice("Reviewed Commit Transfer requires a compatible installed Git executable.")
                        assertEquals(0,begins.get());assertEquals(head,git.summary().head)
                    }else{
                        await("git-pro-branch-load");click("git-pro-branch-load")
                        await("git-pro-branch-name")
                        compose.onNodeWithTag("git-pro-branch-name").performScrollTo().performTextInput("ui-fixture-branch")
                        click("git-pro-branch-review-create")
                        await("git-pro-branch-confirm-create")
                        assertEquals(0,begins.get()) // reviewing a commit is read-only
                        click("git-pro-branch-confirm-create")
                        compose.waitUntil(25_000){finishes.get()==1}
                        assertEquals(originalBranch,git.summary().branch)
                        assertTrue(git.historyGraph().any{"ui-fixture-branch" in it.localBranches})
                        assertEquals(head,git.summary().head)

                        click("git-pro-tags");await("git-pro-tags-load");click("git-pro-tags-load")
                        await("git-pro-tag-name")
                        compose.onNodeWithTag("git-pro-tag-name").performScrollTo().performTextInput("ui-local-tag")
                        click("git-pro-tag-review-create");await("git-pro-tag-confirm-create")
                        assertEquals(1,begins.get())
                        click("git-pro-tag-confirm-create")
                        compose.waitUntil(25_000){finishes.get()==2}
                        val receipt=TermuxShell.get(context).runner(root).execute("git rev-parse --verify refs/tags/ui-local-tag",timeoutMillis=15000)
                        assertTrue(receipt.succeeded);assertEquals(head,receipt.standardOutput.trim())

                        click("git-pro-transfer");await("git-pro-transfer-id")
                        compose.onNodeWithTag("git-pro-transfer-id").performScrollTo().performTextInput(head)
                        click("git-pro-transfer-preview");await("git-pro-transfer-review-revert")
                        click("git-pro-transfer-review-revert");await("git-pro-transfer-confirm")
                        assertEquals(2,begins.get())
                        click("git-pro-transfer-confirm")
                        compose.waitUntil(25_000){finishes.get()==3}
                        assertEquals(3,begins.get());assertFalse(File(root,"later.txt").exists())
                        assertNotEquals(head,git.summary().head)
                        assertEquals(originalBranch,git.summary().branch)
                    }
                }finally{compose.runOnIdle{visible.value=false};compose.waitForIdle()}
            }
        }finally{root.deleteRecursively()}
    }
}
