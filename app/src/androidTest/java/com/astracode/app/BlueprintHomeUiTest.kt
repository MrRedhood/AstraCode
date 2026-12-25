package com.astracode.app

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertTextContains
import com.astracode.app.ui.drawer.WorkspaceKind
import com.astracode.app.ui.drawer.WorkspaceUi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.astracode.ui.screens.*
import com.astracode.ui.models.AtelierSearchResult
import com.astracode.ui.models.AtelierPreview
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import org.junit.Rule
import org.junit.Test

class BlueprintHomeUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun visibleBlueprintHomeRetainsModelPromptAndProjectControls() {
        var prompt by mutableStateOf("")
        var model by mutableStateOf("Choose model")
        var action=""
        compose.setContent {
            AstraCodeTheme {
                EditorWelcomeScreen(
                    modifier=Modifier.fillMaxSize(),displayName="Developer",model=model,providerLabel="Example API",
                    markPosition={},prompt=prompt,onPrompt={prompt=it},onContinue={action=it},
                    navigate={action=it.name},projects=emptyList(),onSelectProject={},
                    onWorkspaces={},onNewProject={action="new"},onNewFile={},onOpenExternalFile={},
                    recent=emptyList(),onResume={},onAttach={}
                )
            }
        }
        compose.onNodeWithText("WORKBENCH · START").assertIsDisplayed()
        val modelCard=compose.onNodeWithTag("home-model").performScrollTo()
        modelCard.assertTextContains("AI model · Example API").assertTextContains("Choose model")
        compose.runOnIdle{model="Example model"}
        modelCard.assertTextContains("Example model").assertTextContains("AI model · Example API").performClick()
        compose.runOnIdle{assertEquals("MODELS",action)}
        compose.onNodeWithTag("home-prompt").performScrollTo().performTextInput("Build a demo")
        compose.onNodeWithTag("home-continue").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("Build a demo",prompt);assertEquals("Build",action)}
        compose.onNodeWithTag("home-workbench").assertDoesNotExist()
        compose.onNodeWithTag("home-agents").assertDoesNotExist()
        compose.onNodeWithTag("home-extensions").assertDoesNotExist()
        compose.onNodeWithTag("home-terminal-status").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("TERMINAL",action)}
        compose.onNodeWithTag("home-new-project").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("new",action)}
    }

    @Test fun phoneHomeShowsPromptAndContinueTogetherBeforeAnyScroll() {
        var prompt by mutableStateOf("")
        var paneWidth by mutableStateOf(360.dp)
        var submitted:Pair<String,String>?=null
        var minTargetPixels=0
        val project=WorkspaceUi("private","Private workspace",WorkspaceKind.Private,"Active private workspace","",0,true)
        compose.setContent {
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,1f)) {
                AstraCodeTheme {
                    SideEffect { minTargetPixels=with(Density(density,1f)){48.dp.roundToPx()} }
                    // The real Home capture has about 576dp of content
                    // between its top bar and bottom navigation. Exercise
                    // that measured height rather than a full-screen fixture.
                    Box(Modifier.width(paneWidth).height(576.dp).testTag("home-phone-pane")) {
                        EditorWelcomeScreen(
                            modifier=Modifier.fillMaxSize(),displayName="",model="Choose model",providerLabel="OpenAI",
                            markPosition={},prompt=prompt,onPrompt={prompt=it},onContinue={submitted=it to prompt},
                            navigate={},projects=listOf(project),onSelectProject={},onWorkspaces={},
                            onNewProject={},onNewFile={},onOpenExternalFile={},recent=emptyList(),
                            onResume={},onAttach={},
                        )
                    }
                }
            }
        }
        fun assertFirstViewport(){
            // Use Compose's raw unclipped semantics geometry rather than
            // converting individual pixel edges to dp and comparing them.
            fun raw(node:SemanticsNode)=Rect(node.positionInRoot,node.size.toSize())
            fun contains(outer:Rect,inner:Rect)=inner.left>=outer.left && inner.top>=outer.top &&
                inner.right<=outer.right && inner.bottom<=outer.bottom
            val pane=raw(compose.onNodeWithTag("home-phone-pane").fetchSemanticsNode())
            val primaryRow=raw(compose.onNodeWithTag("home-primary-action-row").assertIsDisplayed().fetchSemanticsNode())
            val field=compose.onNodeWithTag("home-prompt").assertIsDisplayed().fetchSemanticsNode()
            val action=compose.onNodeWithTag("home-continue").assertIsDisplayed().assertIsEnabled().fetchSemanticsNode()
            val fieldBounds=raw(field)
            val actionBounds=raw(action)
            val geometry="pane=$pane primaryRow=$primaryRow field=$fieldBounds action=$actionBounds visibleField=${field.boundsInRoot} visibleAction=${action.boundsInRoot}"
            assertTrue("Complete primary row must fit initial pane: $geometry",contains(pane,primaryRow))
            for(bounds in listOf(fieldBounds,actionBounds)){
                assertTrue("Complete prompt and primary action must fit the visible row: $geometry",
                    contains(primaryRow,bounds) && contains(pane,bounds))
            }
            // CoreTextField's merged semantics represent the actual editable
            // area after the caller's padding. Its top can legitimately be
            // lower than the top of the aligned sibling button. The necessary
            // relationship is horizontal separation and positive vertical
            // overlap, not arbitrary equality/order of their semantics tops.
            assertTrue("Continue belongs beside the prompt, not beneath the secondary tools: $geometry",
                actionBounds.left>=fieldBounds.right &&
                    minOf(actionBounds.bottom,fieldBounds.bottom)>maxOf(actionBounds.top,fieldBounds.top))
            val hit=action.boundsInRoot
            assertTrue("Continue's complete 48dp visible target must remain within the initial pane: $geometry minimum=${minTargetPixels}px",
                minTargetPixels>0 && hit.width>=minTargetPixels && hit.height>=minTargetPixels &&
                    contains(pane,hit) && hit==actionBounds)
        }
        // Deliberately never call performScrollTo here: both the icon action
        // and the labelled regular-width action must be usable initially.
        assertFirstViewport()
        compose.onNodeWithTag("home-model").assertIsDisplayed().assertTextContains("Choose model")
        compose.onNodeWithTag("home-request-mode-generate").assertIsDisplayed().performTouchInput{click(center)}
        compose.onNodeWithTag("home-request-mode-generate").assertIsSelected()
        // The controlled draft can also be restored while Home is visible.
        compose.runOnIdle { prompt="Generate a demo" }
        val field=compose.onNodeWithTag("home-prompt")
        assertEquals("Generate a demo",field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertFirstViewport()
        compose.onNodeWithTag("home-continue").performTouchInput{click(center)}
        compose.runOnIdle{
            assertEquals("Generate" to "Generate a demo",submitted)
            submitted=null
            paneWidth=384.dp
        }
        compose.onNodeWithText("Continue").assertIsDisplayed()
        assertFirstViewport()
        compose.onNodeWithTag("home-continue").performTouchInput{click(center)}
        compose.runOnIdle{assertEquals("Generate" to "Generate a demo",submitted)}
    }

    @Test fun currentProjectAndActualOperationCardsNavigateAndReflectChanges() {
        var action=""
        var build by mutableStateOf(HomeOperationState.Working)
        var terminal by mutableStateOf(HomeOperationState.SessionOpen)
        val project=WorkspaceUi("app","Demo site",WorkspaceKind.Managed,"App-managed workspace","",2,true)
        compose.setContent {
            AstraCodeTheme {
                EditorWelcomeScreen(
                    modifier=Modifier.fillMaxSize(),displayName="",model="Example model",
                    markPosition={},prompt="",onPrompt={},onContinue={action=it},navigate={action=it.name},
                    projects=listOf(project),onSelectProject={action=it.id},onWorkspaces={action="manage"},
                    onNewProject={},onNewFile={},onOpenExternalFile={},recent=listOf("src/index.js"),
                    onResume={action=it},onAttach={},buildState=build,terminalState=terminal
                )
            }
        }
        // The regular portrait layout keeps the real workspace and prompt
        // in the first viewport, rather than letting decorative masthead
        // spacing push the composer beneath it.
        if(compose.onAllNodesWithTag("home-masthead-regular").fetchSemanticsNodes().isNotEmpty()){
            val heading=compose.onNodeWithTag("home-masthead-regular").assertIsDisplayed().getUnclippedBoundsInRoot()
            val card=compose.onNodeWithTag("home-project-card").assertIsDisplayed().getUnclippedBoundsInRoot()
            val prompt=compose.onNodeWithTag("home-prompt").getUnclippedBoundsInRoot()
            assertTrue("Workspace card follows the compact greeting",card.top>=heading.bottom)
            assertTrue("Prompt begins within the standard phone content viewport: "+(prompt.top-heading.top),
                prompt.top-heading.top<=500.dp)
            for(mode in listOf("build","generate","debug")){
                val bounds=compose.onNodeWithTag("home-request-mode-"+mode).getUnclippedBoundsInRoot()
                assertTrue("Mode retains a 48dp touch target",bounds.bottom-bounds.top>=48.dp&&bounds.right-bounds.left>=48.dp)
            }
        }
        compose.onNodeWithTag("home-active-workspace").performScrollTo().assertTextContains("Demo site").performClick()
        compose.runOnIdle { assertEquals("app",action) }
        val buildCard=compose.onNodeWithTag("home-build-status").performScrollTo().assertTextContains("In progress")
        val bounds=buildCard.getUnclippedBoundsInRoot()
        assertTrue("Operation cards stay at least 48dp tall",bounds.bottom-bounds.top>=48.dp)
        buildCard.performClick()
        compose.runOnIdle {
            assertEquals("BUILD",action)
            build=HomeOperationState.ArtifactReady
        }
        compose.onNodeWithTag("home-build-status").assertTextContains("Last artifact available")
        compose.onNodeWithTag("home-terminal-status").performScrollTo().assertTextContains("Session open").performClick()
        compose.runOnIdle {
            assertEquals("TERMINAL",action)
            terminal=HomeOperationState.ResultAvailable
        }
        compose.onNodeWithTag("home-terminal-status").assertTextContains("Last result available")
        compose.onNodeWithTag("home-git").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("GIT",action) }
        compose.onNodeWithText("src/index.js").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("src/index.js",action) }
    }
    @Test fun narrowLargeTextHomeKeepsModesProjectAndOperationRoutesReadableAndSelectable() {
        var action=""
        var prompt by mutableStateOf("")
        var minWidthPixels=0
        var minHeightPixels=0
        val project=WorkspaceUi("demo","Narrow project",WorkspaceKind.Managed,"App-managed workspace","",3,true)
        compose.setContent {
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)) {
                AstraCodeTheme {
                    val actualDensity=LocalDensity.current
                    SideEffect {
                        minWidthPixels=with(actualDensity){160.dp.roundToPx()}
                        minHeightPixels=with(actualDensity){48.dp.roundToPx()}
                    }
                    Box(Modifier.width(240.dp).fillMaxHeight()) {
                        EditorWelcomeScreen(
                            modifier=Modifier.fillMaxSize(),displayName="",model="Example model",
                            markPosition={},prompt=prompt,onPrompt={prompt=it},onContinue={action=it},
                            navigate={action=it.name},projects=listOf(project),onSelectProject={action=it.id},
                            onWorkspaces={action="manage"},onNewProject={action="new"},
                            onNewFile={},onOpenExternalFile={},recent=listOf("src/main.kt"),
                            onResume={action=it},onAttach={},buildState=HomeOperationState.ArtifactReady,
                            terminalState=HomeOperationState.SessionOpen
                        )
                    }
                }
            }
        }
        val files=compose.onNodeWithTag("home-project-files").performScrollTo().assertIsDisplayed()
        val newProject=compose.onNodeWithTag("home-new-project").performScrollTo().assertIsDisplayed()
        assertTrue("An active project's files are the first workspace action",
            files.getUnclippedBoundsInRoot().bottom <= newProject.getUnclippedBoundsInRoot().top)
        newProject.performClick()
        compose.runOnIdle { assertEquals("new",action) }
        files.performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("TREE",action) }
        compose.onNodeWithTag("home-manage-projects").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("manage",action) }
        compose.onNodeWithTag("home-build-status").performScrollTo().assertIsDisplayed()
            .assertTextContains("Last artifact available").performClick()
        compose.runOnIdle { assertEquals("BUILD",action) }
        compose.onNodeWithTag("home-terminal-status").performScrollTo().assertIsDisplayed()
            .assertTextContains("Session open").performClick()
        compose.runOnIdle { assertEquals("TERMINAL",action) }

        for(mode in listOf("build","generate","debug")) {
            val tag="home-request-mode-"+mode
            val control=compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            val bounds=control.getUnclippedBoundsInRoot()
            // Compare the actual visible hit bounds in pixels. Converting two
            // edges to Dp before subtracting can turn exactly 48dp into 47.999992dp.
            val hit=control.fetchSemanticsNode().boundsInRoot
            assertTrue(minWidthPixels>0 && minHeightPixels>0)
            assertTrue("Large-text mode is full-width and has a reachable touch target: $mode "+
                "expected $minWidthPixels x $minHeightPixels px, got ${hit.width} x ${hit.height}",
                hit.width>=minWidthPixels && hit.height>=minHeightPixels)
            val title=mode.replaceFirstChar { it.uppercaseChar() }
            val label=compose.onNodeWithTag("$tag-label",useUnmergedTree=true).assertIsDisplayed()
            label.assertTextContains(title)
            val labelBounds=label.getUnclippedBoundsInRoot()
            assertTrue("Mode label stays inside its actual control: "+mode,
                labelBounds.left>=bounds.left && labelBounds.right<=bounds.right &&
                    labelBounds.top>=bounds.top && labelBounds.bottom<=bounds.bottom)
            val layout=mutableListOf<TextLayoutResult>()
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult){ it(layout) }
            val measured=layout.single()
            assertEquals(title,measured.layoutInput.text.text)
            assertEquals(2f,measured.layoutInput.density.fontScale,0f)
            assertTrue("Mode label must not be clipped: "+mode+" size="+measured.size+
                " lines="+measured.lineCount,!measured.hasVisualOverflow)
            assertTrue("Mode label must have a real laid-out line: "+mode,measured.lineCount>0)
            assertEquals("Final glyph must be present: "+mode,title.length,
                measured.getLineEnd(measured.lineCount-1,visibleEnd=true))
        }
        val build=compose.onNodeWithTag("home-request-mode-build").performScrollTo().assertIsSelected()
        val generate=compose.onNodeWithTag("home-request-mode-generate").performScrollTo().assertIsNotSelected()
        generate.performClick().assertIsSelected()
        build.assertIsNotSelected()
        compose.onNodeWithTag("home-prompt").performScrollTo().performTextInput("Keep my request")
        compose.onNodeWithTag("home-continue").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Generate",action); assertEquals("Keep my request",prompt) }

        val debug=compose.onNodeWithTag("home-request-mode-debug").performScrollTo().assertIsNotSelected()
        debug.performClick().assertIsSelected()
        generate.assertIsNotSelected()
        compose.onNodeWithTag("home-continue").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("Debug",action); assertEquals("Keep my request",prompt) }
        compose.onNodeWithTag("home-git").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("GIT",action) }
    }

    @Test fun compactSearchRoutesFiltersPreviewAndDuplicateActionsRemainReachable() {
        val hit=AtelierSearchResult("src/main.kt","main.kt","KT",27,"")
        var preview by mutableStateOf<AtelierPreview?>(null)
        var busy by mutableStateOf(false)
        var queryReceipt:List<Any> = emptyList()
        var action=""
        compose.setContent {
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)) {
                AstraCodeTheme {
                    Box(Modifier.width(240.dp).fillMaxHeight()) {
                        SearchScreen(hits=listOf(hit),busy=busy,statusMessage=null,
                            duplicates=emptyList(),duplicatesScanned=false,skippedDuplicateFiles=0,preview=preview,
                            onSearch={q,ext,min,max,hidden->queryReceipt=listOf(q,ext,min,max,hidden)},
                            onFindDuplicates={action="duplicates"},
                            onOpenPath={action=it},
                            onPreviewPath={preview=AtelierPreview(it,27,"Local preview","fun main() {}")},
                            onClosePreview={preview=null})
                    }
                }
            }
        }
        compose.onNodeWithText("Search & inspect").assertIsDisplayed()
        val filters=compose.onNodeWithTag("workspace-search-filters").performScrollTo().assertIsNotSelected()
        filters.performClick().assertIsSelected()
        val minimum=compose.onNodeWithTag("workspace-search-min").performScrollTo().assertIsDisplayed()
        val maximum=compose.onNodeWithTag("workspace-search-max").performScrollTo().assertIsDisplayed()
        assertTrue("Large-text size filters use readable stacked layout",
            maximum.getUnclippedBoundsInRoot().top>=minimum.getUnclippedBoundsInRoot().bottom)
        compose.onNodeWithTag("workspace-search-hidden").performScrollTo().performClick()
        val query=compose.onNodeWithTag("workspace-search-query").performScrollTo()
        query.performTextInput("main")
        query.performImeAction()
        compose.runOnIdle { assertEquals(listOf("main","","","",true),queryReceipt) }
        val submit=compose.onNodeWithTag("workspace-search-submit").performScrollTo().assertIsDisplayed()
        compose.runOnIdle{busy=true}
        submit.assertIsNotEnabled()
        compose.runOnIdle{busy=false}
        submit.performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("main","","","",true),queryReceipt) }
        compose.onNodeWithTag("workspace-search-preview-"+hit.path).performScrollTo().performClick()
        compose.onNodeWithText("READ-ONLY PREVIEW").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("fun main() {}").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("workspace-search-close-preview").performScrollTo().performClick()
        compose.onNodeWithText("READ-ONLY PREVIEW").assertDoesNotExist()
        compose.onNodeWithTag("workspace-search-open-"+hit.path).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(hit.path,action) }
        compose.onNodeWithTag("workspace-search-duplicates").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("duplicates",action) }
    }

    @Test fun homePickerNeverAttachesToAnotherProjectOrConversationAfterResultOrInspection(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val directory=File(context.cacheDir,"preview-apks/home-attachment-"+java.util.UUID.randomUUID()).apply{check(mkdirs())}
        fun uri(name:String):Uri{
            val file=File(directory,name).apply{writeText("sentinel "+name)}
            return FileProvider.getUriForFile(context,context.packageName+".previewfiles",file)
        }
        val first=uri("first.txt")
        val staleResult=uri("late-result.txt")
        val staleInspection=uri("late-inspection.txt")
        val last=uri("last.txt")
        val draftsA=ChatDrafts()
        val draftsB=ChatDrafts()
        val storageA=Any()
        val storageB=Any()
        val a=HomeAttachmentTarget("a",storageA,null,draftsA)
        val b=HomeAttachmentTarget("b",storageB,null,draftsB)
        val anotherConversation=HomeAttachmentTarget("b",storageB,"thread-b",draftsB)
        var active by mutableStateOf(a)
        var navigationCount by mutableIntStateOf(0)
        var inspectionCount by mutableIntStateOf(0)
        val notices=mutableStateListOf<String>()
        val releaseInspection=CompletableDeferred<Unit>()
        val registry=object:ActivityResultRegistry(){
            var launches=0
            var outstanding:Int?=null
            override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?){
                check(outstanding==null)
                outstanding=requestCode
                launches++
            }
            fun result(uris:List<Uri>){
                val code=checkNotNull(outstanding)
                outstanding=null
                check(dispatchResult(code,uris))
            }
        }
        val owner=object:ActivityResultRegistryOwner{override val activityResultRegistry:ActivityResultRegistry=registry}
        try{
            compose.setContent{
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner){
                    AstraCodeTheme{
                        val pick=rememberScopedHomeAttachmentPicker(
                            currentTarget={active},
                            onAttached={navigationCount++},
                            notice={notices.add(it)},
                            inspect={uris->
                                inspectionCount++
                                if(staleInspection in uris)releaseInspection.await()
                                withContext(Dispatchers.IO){uris.map{ChatFile.inspect(context,it)}}
                            },
                        )
                        EditorWelcomeScreen(
                            modifier=Modifier.fillMaxSize(),displayName="",model="Example model",
                            markPosition={},prompt="",onPrompt={},onContinue={},navigate={},projects=emptyList(),
                            onSelectProject={},onWorkspaces={},onNewProject={},onNewFile={},onOpenExternalFile={},
                            recent=emptyList(),onResume={},onAttach=pick,
                        )
                    }
                }
            }
            val attach=compose.onNodeWithContentDescription("Attach text")
            fun launchPick(){attach.performScrollTo().assertIsDisplayed().performClick()}
            launchPick()
            compose.runOnIdle{registry.result(listOf(first))}
            compose.waitUntil(10_000){navigationCount==1}
            compose.runOnIdle{
                assertEquals(listOf(first),draftsA.attachments[null].orEmpty().map{it.uri})
                assertEquals(1,inspectionCount)
            }
            // A second launch while the first picker is outstanding isn't
            // allowed to replace the original workspace ticket.
            launchPick()
            launchPick()
            compose.runOnIdle{
                assertEquals(2,registry.launches)
                active=b
            }
            compose.waitForIdle()
            compose.runOnIdle{registry.result(listOf(staleResult))}
            compose.waitUntil(5_000){notices.size==1}
            compose.runOnIdle{
                assertEquals(1,inspectionCount)
                assertEquals(1,navigationCount)
                assertTrue(draftsB.attachments.isEmpty())
                assertEquals(listOf(first),draftsA.attachments[null].orEmpty().map{it.uri})
                assertEquals("Project or conversation changed. Attach again from Home.",notices.single())
            }
            // Result accepted initially, then the real content-provider
            // inspection is suspended while the selected thread changes.
            launchPick()
            compose.runOnIdle{registry.result(listOf(staleInspection))}
            compose.waitUntil(5_000){inspectionCount==2}
            compose.runOnIdle{
                active=anotherConversation
                draftsB.select("thread-b")
            }
            compose.waitForIdle()
            releaseInspection.complete(Unit)
            compose.waitUntil(10_000){notices.size==2}
            compose.runOnIdle{
                assertEquals(1,navigationCount)
                assertTrue(draftsB.attachments.isEmpty())
                assertEquals(listOf(first),draftsA.attachments[null].orEmpty().map{it.uri})
                assertEquals(notices[0],notices[1])
            }
            // An ordinary cancellation frees the picker, and a subsequent
            // valid result attaches to only the newly chosen conversation.
            launchPick()
            compose.runOnIdle{registry.result(emptyList())}
            compose.waitForIdle()
            launchPick()
            compose.runOnIdle{registry.result(listOf(last))}
            compose.waitUntil(10_000){navigationCount==2}
            compose.runOnIdle{
                assertEquals(listOf(last),draftsB.attachments["thread-b"].orEmpty().map{it.uri})
                assertEquals(3,inspectionCount)
                assertEquals(2,notices.size)
                assertEquals(listOf(first),draftsA.attachments[null].orEmpty().map{it.uri})
            }
        }finally{
            releaseInspection.complete(Unit)
            directory.deleteRecursively()
        }
    }

}
