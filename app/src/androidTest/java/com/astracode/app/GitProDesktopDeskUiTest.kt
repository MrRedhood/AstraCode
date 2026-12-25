package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

    @Test fun completeSelectiveReviewShowsEveryOriginalLineAndNeverSelectsUnopenedLongParts(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"git-pro-complete-review").toFile()
        val git=WorkspaceGit(root)
        try{
            git.initialize()
            val source=File(root,"fixture.txt")
            val original=(1..96).joinToString("\n",postfix="\n"){"old-$it"}
            source.writeText(original)
            git.stage(source.name)
            val head=git.commit(git.summary(),"Fixture","fixture@example.invalid","Original")
            val longLine="L".repeat(2046)+"\uD83D\uDE03"+"X".repeat(4300)+"-exact-end"
            val marker="LAST-CHANGED-EXACT"
            val current=(1..96).joinToString("\n",postfix="\n"){"new-$it"}+longLine+"\n"+marker+"\n"
            source.writeText(current)
            // Real JGit working-tree patch from the private project; the
            // UI uses the same immutable parsed hunk/index selection as the
            // optional native Git adapter. No native executable is needed
            // for this review regression, and it must not modify Git state.
            val preview=git.diffPreview(source.name,false)
            assertFalse(preview.truncated)
            assertEquals(com.astracode.connectors.GitDiffKind.PATCH,preview.kind)
            val patch=parseGitProPatch(source.name,preview.text,GitProSnapshot(head,"fixture","",""))
            val block=patch.hunks.single()
            val pages=gitProReviewPages(block)
            val pieces=pages.flatten()
            assertTrue(block.lines.size>180)
            assertTrue(pages.size>1)
            for(index in block.lines.indices){
                val fragments=pieces.filter{it.line==index}
                assertEquals(block.lines[index],fragments.joinToString(""){it.text})
                assertEquals(fragments.indices.toList(),fragments.map{it.part})
            }
            assertTrue(pages.all{it.size<=24&&it.sumOf{part->part.text.length}<=4096})
            assertTrue(pieces.none{it.text.isNotEmpty()&&Character.isHighSurrogate(it.text.last())})
            var selected by mutableStateOf(emptySet<Int>())
            compose.setContent{
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,1.5f)){
                    AstraCodeTheme{
                        Box(Modifier.width(240.dp).height(510.dp)){
                            Column(Modifier.verticalScroll(rememberScrollState())){
                                GitProHunkSelection(block,selected,{selected=it},true)
                            }
                        }
                    }
                }
            }
            val whole=compose.onNodeWithTag("git-pro-review-select-all")
            whole.performScrollTo().assertIsDisplayed().assertIsNotEnabled()
            val longIndex=block.lines.indexOfFirst{it.startsWith("+L")}
            val markerIndex=block.lines.indexOf("+$marker")
            assertTrue(longIndex>=0&&markerIndex>=0)
            val firstLongPage=pages.indexOfFirst{parts->parts.any{it.line==longIndex}}
            assertTrue(pages.lastIndex>firstLongPage)
            for((page,fragments) in pages.withIndex()){
                compose.onNodeWithTag("git-pro-review-page").performScrollTo().assertTextContains("Page ${page+1} / ${pages.size}")
                // Each page's exact source text is present, including the
                // 200th changed line and the portion beyond the old 400-char cap.
                (listOf(fragments.first(),fragments.last())+fragments.filter{it.line==longIndex})
                    .map{it.text}.distinct().forEach{exact->
                        compose.onAllNodesWithText(exact,useUnmergedTree=true).assertCountEquals(fragments.count{it.text==exact})
                    }
                if(page==firstLongPage){
                    val first=fragments.first{it.line==longIndex}
                    compose.onNodeWithTag("git-pro-review-line-$longIndex-${first.part}").assertIsNotEnabled()
                }
                if(page<pages.lastIndex){
                    whole.assertIsNotEnabled()
                    compose.onNodeWithTag("git-pro-review-next").performScrollTo().assertIsDisplayed().performTouchInput{click(center)}
                }
            }
            compose.runOnIdle{assertTrue(selected.isEmpty())}
            val markerControl=compose.onNodeWithTag("git-pro-review-line-$markerIndex-0")
            compose.onNodeWithTag("git-pro-review-lines").performScrollTo()
            markerControl.performScrollTo().assertIsDisplayed().assertIsEnabled().performTouchInput{click(center)}
            compose.runOnIdle{
                assertEquals(setOf(markerIndex),selected)
                val partial=gitProSelectedPatch(patch,0,selected)
                assertTrue(partial.contains("\n+$marker\n"))
                assertFalse(partial.contains("\n+$longLine\n"))
            }
            whole.performScrollTo().assertIsDisplayed().assertIsEnabled().performTouchInput{click(center)}
            compose.runOnIdle{
                val expected=block.lines.indices.filter{block.lines[it].startsWith("+")||block.lines[it].startsWith("-")}.toSet()
                assertEquals(expected,selected)
                val full=gitProSelectedPatch(patch,0,selected)
                assertEquals(block.lines,full.removePrefix(patch.prefix).substringAfter('\n').removeSuffix("\n").split('\n'))
            }
            whole.performScrollTo().performTouchInput{click(center)}
            compose.runOnIdle{assertTrue(selected.isEmpty())}
            assertEquals(current,source.readText())
            assertEquals(head,git.summary().head)
            assertTrue(git.summary().staged.isEmpty())
        }finally{root.deleteRecursively()}
    }
}
