package com.astracode.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.Comparator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun resetWorkspace() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("astracode_workspace", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("astracode_ai_preferences", android.content.Context.MODE_PRIVATE)
            .edit()
            .remove("ai_floating_button_x_dp")
            .remove("ai_floating_button_y_dp")
            .commit()
        context.contentResolver.persistedUriPermissions.forEach { permission ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    permission.uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        val workspace = context.filesDir.toPath().resolve("workspace")
        if (Files.exists(workspace)) {
            Files.walk(workspace).use { paths ->
                paths.filter { it != workspace }
                    .sorted(Comparator.reverseOrder<java.nio.file.Path>())
                    .forEach { Files.deleteIfExists(it) }
            }
        }
        File(context.filesDir, "named-workspaces").deleteRecursively()
        recreateToFiles()
    }

    private fun recreateToFiles() {
        composeRule.activityRule.scenario.recreate()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithTag("bottom-nav-files").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("bottom-nav-files").performClick()
    }


    private fun currentEditableEditorText(): String = composeRule
        .onNodeWithTag("file-editor-input")
        .fetchSemanticsNode()
        .config[SemanticsProperties.EditableText]
        .text

    @Test
    fun committedBlamePageIsOptInAndClearsWhenEditing() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.filesDir,"workspace")
        root.mkdirs()
        val git=com.astracode.connectors.WorkspaceGit(root);git.initialize()
        val file=root.resolve("BlameFixture.kt")
        val content="val first=1\nval second=2"
        file.writeText(content)
        git.stage(file.name)
        val head=git.commit(git.summary(),"Fixture","fixture@example.test","Commit source")
        recreateToFiles()
        composeRule.waitUntil(timeoutMillis=10000){
            runCatching{composeRule.onNodeWithTag("entry-BlameFixture.kt").assertIsDisplayed()}.isSuccess
        }
        composeRule.onNodeWithTag("entry-BlameFixture.kt").performClick()
        composeRule.waitUntil(timeoutMillis=10000){
            runCatching{composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed()}.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performSemanticsAction(SemanticsActions.SetSelection){it(0,0,true)}
        composeRule.onNodeWithTag("editor-command-palette").performClick()
        composeRule.onNodeWithTag("editor-command-search").performTextInput("inline Git blame")
        composeRule.onNodeWithText("Toggle inline Git blame from current committed line").performClick()
        composeRule.waitUntil(timeoutMillis=15000){
            composeRule.onAllNodesWithText("Committed blame · HEAD "+head.take(8)+" · lines 1–2").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(content,file.readText())
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("val first=3")
        composeRule.waitUntil(timeoutMillis=10000){
            composeRule.onAllNodesWithText("Committed blame · HEAD "+head.take(8)+" · lines 1–2").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun canCreateEditSaveAndReopenAWorkspaceFile() {
        composeRule.onNodeWithText("AstraCode").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Add workspace folder").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-create-menu-button").performClick()
        composeRule.onNodeWithTag("new-file-button").performClick()
        composeRule.onNodeWithTag("new-file-name-input").performTextInput("Hello.kt")
        composeRule.onNodeWithTag("confirm-create-file").performClick()

        val editor = composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { editor.assertIsDisplayed() }.isSuccess
        }
        editor.assertIsDisplayed()
        val expectedText = "fun main() = println(\"AstraCode\")"
        editor.performTextInput(expectedText)
        composeRule.onNodeWithTag("save-file-button").performClick()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val savedFile = context.filesDir.toPath().resolve("workspace/Hello.kt")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { String(Files.readAllBytes(savedFile), Charsets.UTF_8) == expectedText }.getOrDefault(false)
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("FILE EDITOR").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Hello.kt").assertIsDisplayed()
        composeRule.onNodeWithText("Hello.kt").performClick()
        composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed()
        composeRule.onNodeWithTag("file-editor-input")
            .assertTextContains("fun main() = println(\"AstraCode\")", substring = true)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun optedInJsonSaveFormatsActualFileAndValidBuffer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("astracode_ai_preferences", android.content.Context.MODE_PRIVATE)
        val key = offlineFormatKey("private")
        val previous = prefs.getBoolean(key, false)
        val previousAutoSave = prefs.getBoolean("editor_auto_save", true)
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val target = workspace.resolve("OfflineFormat.json")
        Files.write(target, byteArrayOf())
        prefs.edit().putBoolean(key,true).putBoolean("editor_auto_save",false).commit()
        try {
            recreateToFiles()
            composeRule.waitUntil(timeoutMillis=5000) {
                runCatching { composeRule.onNodeWithTag("workspace-file-list").assertIsDisplayed() }.isSuccess
            }
            composeRule.onNodeWithTag("workspace-file-list").performScrollToNode(hasTestTag("entry-OfflineFormat.json"))
            composeRule.onNodeWithTag("entry-OfflineFormat.json").performClick()
            val editor=composeRule.onNodeWithTag("file-editor-input")
            composeRule.waitUntil(timeoutMillis=5000){runCatching{editor.assertIsDisplayed()}.isSuccess}
            editor.performClick().performTextInput("""{"a":1}""")
            val expected="{\n  \"a\": 1\n}\n"
            composeRule.onNodeWithTag("save-file-button").performClick()
            composeRule.waitUntil(timeoutMillis=10000){
                runCatching{String(Files.readAllBytes(target),Charsets.UTF_8)==expected && currentEditableEditorText()==expected}.getOrDefault(false)
            }
            assertEquals(expected,String(Files.readAllBytes(target),Charsets.UTF_8))
            assertEquals(expected,currentEditableEditorText())

            // The persisted formatter result is itself an undoable edit.
            // The visible editor and piece-table history must already agree;
            // a new keystroke must not be required to resynchronize them.
            editor.performClick()
            fun history(redo:Boolean) {
                editor.performKeyInput {
                    keyDown(Key.CtrlLeft)
                    pressKey(if(redo) Key.Y else Key.Z)
                    keyUp(Key.CtrlLeft)
                }
            }
            history(false)
            composeRule.waitUntil(5000) {
                runCatching {
                    assertEquals("""{"a":1}""",currentEditableEditorText())
                    composeRule.onNodeWithTag("editor-find-message").assertTextContains("Undid edit.")
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag("save-file-button").assertIsEnabled()
            assertEquals(expected,String(Files.readAllBytes(target),Charsets.UTF_8))
            history(false)
            composeRule.waitUntil(5000) { runCatching { currentEditableEditorText()=="" }.getOrDefault(false) }
            history(true)
            composeRule.waitUntil(5000) { runCatching { currentEditableEditorText()=="""{"a":1}""" }.getOrDefault(false) }
            history(true)
            composeRule.waitUntil(5000) { runCatching { currentEditableEditorText()==expected }.getOrDefault(false) }
            composeRule.onNodeWithTag("save-file-button").assertIsNotEnabled()
            assertEquals(expected,String(Files.readAllBytes(target),Charsets.UTF_8))
            assertEquals(expected,currentEditableEditorText())
        }finally{prefs.edit().putBoolean(key,previous).putBoolean("editor_auto_save",previousAutoSave).commit()}
    }


    @Test
    fun kotlinAutocompleteSuggestsAndAppliesThroughTheWorkspaceEditor() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val sourceFile = workspace.resolve("Completion.kt")
        Files.write(sourceFile, byteArrayOf())
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-file-list").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-file-list")
            .performScrollToNode(hasTestTag("entry-Completion.kt"))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-Completion.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-Completion.kt").performClick()
        val editor = composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { editor.assertIsDisplayed() }.isSuccess
        }
        editor.performClick().performTextInput("fun pri")
        composeRule.onNodeWithTag("editor-completion-println").assertIsDisplayed()
        composeRule.onNodeWithTag("editor-completion-println").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { assertEquals("fun println", currentEditableEditorText()) }.isSuccess
        }
        assertEquals("fun println", currentEditableEditorText())
        composeRule.waitUntil(timeoutMillis = 10_000) {
            String(Files.readAllBytes(sourceFile), Charsets.UTF_8) == "fun println"
        }
        assertEquals("fun println", String(Files.readAllBytes(sourceFile), Charsets.UTF_8))
    }


    @Test
    fun workspaceAutocompleteUsesSavedSiblingProjectDeclarations() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        Files.write(workspace.resolve("Registry.kt"),"class UniqueWorkspaceFormatter".toByteArray(Charsets.UTF_8))
        val sourceFile=workspace.resolve("UseRegistry.kt")
        Files.write(sourceFile,byteArrayOf())
        recreateToFiles()
        composeRule.waitUntil(timeoutMillis=5000) {
            runCatching { composeRule.onNodeWithTag("workspace-file-list").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-file-list").performScrollToNode(hasTestTag("entry-UseRegistry.kt"))
        composeRule.waitUntil(timeoutMillis=5000) { runCatching { composeRule.onNodeWithTag("entry-UseRegistry.kt").assertIsDisplayed() }.isSuccess }
        composeRule.onNodeWithTag("entry-UseRegistry.kt").performClick()
        val editor=composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis=5000) { runCatching { editor.assertIsDisplayed() }.isSuccess }
        editor.performClick().performTextInput("fun use() = UniqueWork")
        composeRule.waitUntil(timeoutMillis=15000) {
            runCatching { composeRule.onNodeWithTag("editor-completion-UniqueWorkspaceFormatter").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("editor-completion-UniqueWorkspaceFormatter").performClick()
        composeRule.waitUntil(timeoutMillis=5000) { runCatching {
            assertEquals("fun use() = UniqueWorkspaceFormatter",currentEditableEditorText())
        }.isSuccess }
    }

    @Test
    fun multiCursorTypingEditsBothOccurrencesAndSavesThroughEditor() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val workspace=context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val sourceFile=workspace.resolve("Multi.kt")
        Files.write(sourceFile,"val foo = foo + foobar".toByteArray(Charsets.UTF_8))
        recreateToFiles()
        composeRule.waitUntil(timeoutMillis=5000){runCatching{composeRule.onNodeWithTag("entry-Multi.kt").assertIsDisplayed()}.isSuccess}
        composeRule.onNodeWithTag("entry-Multi.kt").performClick()
        val editor=composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis=5000){runCatching{editor.assertIsDisplayed()}.isSuccess}
        editor.performClick()
        editor.performSemanticsAction(SemanticsActions.SetSelection){it(4,7,true)}
        composeRule.onNodeWithTag("editor-multi-select").assertIsEnabled().performClick()
        composeRule.onNodeWithText("2 selections").assertIsDisplayed()
        editor.performTextInput("item")
        composeRule.waitUntil(timeoutMillis=5000){runCatching{assertEquals("val item = item + foobar",currentEditableEditorText())}.isSuccess}
        composeRule.onNodeWithTag("save-file-button").performClick()
        composeRule.waitUntil(timeoutMillis=10000){String(Files.readAllBytes(sourceFile),Charsets.UTF_8)=="val item = item + foobar"}
    }

    @Test
    fun multipleWorkspaceEditorTabsKeepDraftsSeparateAndSaveCorrectFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        Files.write(workspace.resolve("README.txt"), "Workspace fixture\n".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("Main.kt"), "fun main() = Unit\n".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-README.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-README.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("Workspace fixture", substring = true)
            }.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("README unsaved draft")
        composeRule.onNodeWithTag("editor-back").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-Main.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-Main.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("fun main() = Unit", substring = true)
            }.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("fun main() = 42")

        composeRule.onNodeWithTag("editor-tabs")
            .performScrollToNode(hasTestTag("editor-tab-README.txt"))
        composeRule.onNodeWithTag("editor-tab-README.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { assertEquals("README unsaved draft", currentEditableEditorText()) }.isSuccess
        }
        composeRule.onNodeWithTag("editor-tabs")
            .performScrollToNode(hasTestTag("editor-tab-Main.kt"))
        composeRule.onNodeWithTag("editor-tab-Main.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { assertEquals("fun main() = 42", currentEditableEditorText()) }.isSuccess
        }
        composeRule.onNodeWithTag("save-file-button").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { String(Files.readAllBytes(workspace.resolve("Main.kt")), Charsets.UTF_8) == "fun main() = 42" }.getOrDefault(false)
        }

        composeRule.onNodeWithTag("editor-tabs")
            .performScrollToNode(hasTestTag("editor-tab-README.txt"))
        composeRule.onNodeWithTag("editor-tab-README.txt").performClick()
        composeRule.onNodeWithTag("save-file-button").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { String(Files.readAllBytes(workspace.resolve("README.txt")), Charsets.UTF_8) == "README unsaved draft" }.getOrDefault(false)
        }
        assertEquals("fun main() = 42", String(Files.readAllBytes(workspace.resolve("Main.kt")), Charsets.UTF_8))
        assertEquals("README unsaved draft", String(Files.readAllBytes(workspace.resolve("README.txt")), Charsets.UTF_8))
    }

    @Test
    fun editorTabClosePromptDoesNotRaceAutosave() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val file = workspace.resolve("README.txt")
        val keepOpenFile = workspace.resolve("KeepOpen.txt")
        val original = "original\n"
        val draft = "unsaved draft"
        Files.write(file, original.toByteArray(Charsets.UTF_8))
        Files.write(keepOpenFile, "keep this tab open".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-README.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-README.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("editor-back").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-KeepOpen.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-KeepOpen.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("keep this tab open", substring = true)
            }.isSuccess
        }

        // Open two files before editing so the tab strip and close button are visible.
        composeRule.onNodeWithTag("editor-tab-README.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains(original.trim(), substring = true)
            }.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement(draft)
        composeRule.onNodeWithTag("editor-tab-close-README.txt").performClick()

        // Closing a dirty tab either opens the discard prompt or waits for autosave and closes it.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            val promptVisible = runCatching {
                composeRule.onNodeWithTag("editor-tab-discard-confirm").assertIsDisplayed()
            }.isSuccess
            val closeControlGone = composeRule.onAllNodesWithTag("editor-tab-close-README.txt")
                .fetchSemanticsNodes().isEmpty()
            promptVisible || closeControlGone
        }

        val promptVisible = runCatching {
            composeRule.onNodeWithTag("editor-tab-discard-confirm").assertIsDisplayed()
        }.isSuccess
        if (promptVisible) {
            // Keep the draft, allow autosave to finish, then close the now-clean tab.
            composeRule.onNodeWithTag("editor-tab-discard-cancel").performClick()
            composeRule.waitUntil(timeoutMillis = 10_000) {
                runCatching {
                    String(Files.readAllBytes(file), Charsets.UTF_8) == draft
                }.getOrDefault(false)
            }
            composeRule.onNodeWithTag("editor-tab-close-README.txt").performClick()
        }

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("editor-tab-close-README.txt")
                .fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { String(Files.readAllBytes(file), Charsets.UTF_8) == draft }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("file-editor-input")
            .assertTextContains("keep this tab open", substring = true)

        composeRule.onNodeWithTag("editor-back").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-README.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-README.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains(draft, substring = true)
            }.isSuccess
        }
        assertEquals(draft, String(Files.readAllBytes(file), Charsets.UTF_8))
    }

    @Test
    fun editorTabAccessibleCloseKeepsUnsavedDraftUntilReviewed(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_ai_preferences",android.content.Context.MODE_PRIVATE)
        val oldAuto=prefs.getBoolean("editor_auto_save",true)
        val first=File(context.filesDir,"workspace/AccessibleDraft.txt")
        val second=File(context.filesDir,"workspace/KeepAccessible.txt")
        first.parentFile!!.mkdirs();first.writeText("original");second.writeText("second file")
        prefs.edit().putBoolean("editor_auto_save",false).commit()
        try{
            recreateToFiles()
            fun open(name:String,expected:String){
                composeRule.waitUntil(10_000){
                    runCatching{composeRule.onNodeWithTag("entry-"+name).assertIsDisplayed()}.isSuccess
                }
                composeRule.onNodeWithTag("entry-"+name).performClick()
                composeRule.waitUntil(10_000){runCatching{assertEquals(expected,currentEditableEditorText())}.isSuccess}
            }
            open(first.name,"original")
            composeRule.onNodeWithTag("editor-back").performClick()
            open(second.name,"second file")
            composeRule.onNodeWithTag("editor-tabs").performScrollToNode(hasTestTag("editor-tab-"+first.name))
            val tab=composeRule.onNodeWithTag("editor-tab-"+first.name)
            tab.performClick()
            composeRule.waitUntil(5_000){runCatching{assertEquals("original",currentEditableEditorText())}.isSuccess}
            val draft="unsaved reviewed draft"
            composeRule.onNodeWithTag("file-editor-input").performTextReplacement(draft)
            composeRule.waitUntil(5_000){
                runCatching{
                    assertTrue(tab.fetchSemanticsNode().config[SemanticsProperties.Selected])
                    assertEquals("Unsaved changes",tab.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
                }.isSuccess
            }
            assertEquals("original",first.readText())
            composeRule.onNodeWithContentDescription("Close "+first.name).assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("editor-tab-discard-confirm").assertIsDisplayed()
            composeRule.onNodeWithTag("editor-tab-discard-cancel").performClick()
            composeRule.waitUntil(5_000){runCatching{assertEquals(draft,currentEditableEditorText())}.isSuccess}
            assertEquals("original",first.readText())
            assertEquals("Unsaved changes",tab.fetchSemanticsNode().config[SemanticsProperties.StateDescription])

            // Explicitly save the kept draft before requesting a clean close.
            composeRule.onNodeWithTag("save-file-button").performClick()
            composeRule.waitUntil(10_000){
                first.readText()==draft&&runCatching{composeRule.onNodeWithTag("save-file-button").assertIsNotEnabled()}.isSuccess
            }
            composeRule.onNodeWithContentDescription("Close "+first.name).performClick()
            composeRule.waitUntil(10_000){
                composeRule.onAllNodesWithTag("editor-tab-close-"+first.name).fetchSemanticsNodes().isEmpty()
            }
            assertEquals(draft,first.readText())
            composeRule.waitUntil(5_000){runCatching{assertEquals("second file",currentEditableEditorText())}.isSuccess}
        }finally{prefs.edit().putBoolean("editor_auto_save",oldAuto).commit()}
    }

    @Test
    fun editorTabsCanCloseAndFilesCanReopenFromWorkspace() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        Files.write(workspace.resolve("WorkspaceClose.txt"), "Workspace close fixture\n".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("KeepOpen.txt"), "Keep this other tab open".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-WorkspaceClose.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-WorkspaceClose.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("Workspace close fixture", substring = true)
            }.isSuccess
        }

        // Return to the workspace without editing, then open a second file to show the tab strip.
        composeRule.onNodeWithTag("editor-back").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-KeepOpen.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-KeepOpen.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("Keep this other tab open", substring = true)
            }.isSuccess
        }
        // Set a known caret in the surviving tab before switching. The
        // path-keyed replacement panel must restore it when closing the active tab.
        val editor = composeRule.onNodeWithTag("file-editor-input")
        editor.performClick()
        editor.performSemanticsAction(SemanticsActions.SetSelection) { it(5, 5, true) }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                assertEquals(androidx.compose.ui.text.TextRange(5), editor.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            }.isSuccess
        }
        composeRule.onNodeWithTag("editor-tabs").performScrollToNode(hasTestTag("editor-tab-WorkspaceClose.txt"))
        composeRule.onNodeWithTag("editor-tab-WorkspaceClose.txt").performClick()
        composeRule.onNodeWithTag("editor-tab-close-WorkspaceClose.txt").assertIsDisplayed()
        composeRule.onNodeWithTag("editor-tab-close-WorkspaceClose.txt").performClick()

        // Closing the active tab selects the remaining open tab.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("Keep this other tab open", substring = true)
            }.isSuccess
        }
        composeRule.onAllNodesWithTag("editor-tab-close-WorkspaceClose.txt").assertCountEquals(0)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                assertEquals(androidx.compose.ui.text.TextRange(5), editor.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            }.isSuccess
        }
        // Type through the actual editor at the restored caret and save the
        // surviving file, not the closed file. A reset to zero would corrupt
        // the expected insertion position even if the text itself survived.
        editor.performTextInput("still ")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { assertEquals("Keep still this other tab open", currentEditableEditorText()) }.isSuccess
        }
        composeRule.onNodeWithTag("save-file-button").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            String(Files.readAllBytes(workspace.resolve("KeepOpen.txt")), Charsets.UTF_8) == "Keep still this other tab open"
        }
        composeRule.onNodeWithTag("editor-back").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-WorkspaceClose.txt").assertIsDisplayed() }.isSuccess
        }

        // Reopening the closed file adds it beside the still-open tab, restoring the tab strip.
        composeRule.onNodeWithTag("entry-WorkspaceClose.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("Workspace close fixture", substring = true)
            }.isSuccess
        }
        composeRule.onNodeWithTag("editor-tab-close-WorkspaceClose.txt").assertIsDisplayed()
        assertEquals(
            "Workspace close fixture\n",
            String(Files.readAllBytes(workspace.resolve("WorkspaceClose.txt")), Charsets.UTF_8),
        )
    }

    @Test
    fun switchingEditorTabsRestoresEachUnsavedDraft() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val firstFile = workspace.resolve("DraftOne.kt")
        val secondFile = workspace.resolve("DraftTwo.kt")
        Files.write(firstFile, "first saved".toByteArray(Charsets.UTF_8))
        Files.write(secondFile, "second saved".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.onNodeWithTag("workspace-file-list")
            .performScrollToNode(hasTestTag("entry-DraftOne.kt"))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-DraftOne.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-DraftOne.kt").performClick()
        val editor = composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { editor.assertTextContains("first saved", substring = true) }.isSuccess
        }
        editor.performTextReplacement("first unsaved draft")

        composeRule.onNodeWithTag("editor-back").performClick()
        composeRule.onNodeWithTag("workspace-file-list")
            .performScrollToNode(hasTestTag("entry-DraftTwo.kt"))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-DraftTwo.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-DraftTwo.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { editor.assertTextContains("second saved", substring = true) }.isSuccess
        }
        editor.performTextReplacement("second unsaved draft")

        composeRule.onNodeWithTag("editor-tab-DraftOne.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                assertEquals(
                    "first unsaved draft",
                    editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
                )
            }.isSuccess
        }
        composeRule.onNodeWithTag("editor-tab-DraftTwo.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                assertEquals(
                    "second unsaved draft",
                    editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
                )
            }.isSuccess
        }

        composeRule.waitUntil(timeoutMillis = 10_000) {
            String(Files.readAllBytes(firstFile), Charsets.UTF_8) == "first unsaved draft" &&
                String(Files.readAllBytes(secondFile), Charsets.UTF_8) == "second unsaved draft"
        }
        assertEquals("first unsaved draft", String(Files.readAllBytes(firstFile), Charsets.UTF_8))
        assertEquals("second unsaved draft", String(Files.readAllBytes(secondFile), Charsets.UTF_8))
    }

    @Test
    fun switchingBetweenDirtyTabsRepeatedlyKeepsDraftsWithTheirFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val firstFile = workspace.resolve("DraftOne.kt")
        val secondFile = workspace.resolve("DraftTwo.kt")
        Files.write(firstFile, "first saved".toByteArray(Charsets.UTF_8))
        Files.write(secondFile, "second saved".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-DraftOne.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-DraftOne.kt").performClick()
        val editor = composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { editor.assertTextContains("first saved", substring = true) }.isSuccess
        }
        editor.performTextReplacement("first draft 0")
        composeRule.onNodeWithTag("editor-back").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-DraftTwo.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-DraftTwo.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { editor.assertTextContains("second saved", substring = true) }.isSuccess
        }
        editor.performTextReplacement("second draft 0")

        repeat(15) { iteration ->
            composeRule.onNodeWithTag("editor-tabs")
                .performScrollToNode(hasTestTag("editor-tab-DraftOne.kt"))
            composeRule.onNodeWithTag("editor-tab-DraftOne.kt").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    assertEquals("first draft $iteration", currentEditableEditorText())
                }.isSuccess
            }
            editor.performTextReplacement("first draft ${iteration + 1}")

            composeRule.onNodeWithTag("editor-tabs")
                .performScrollToNode(hasTestTag("editor-tab-DraftTwo.kt"))
            composeRule.onNodeWithTag("editor-tab-DraftTwo.kt").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    assertEquals("second draft $iteration", currentEditableEditorText())
                }.isSuccess
            }
            editor.performTextReplacement("second draft ${iteration + 1}")
        }

        composeRule.onNodeWithTag("editor-tabs")
            .performScrollToNode(hasTestTag("editor-tab-DraftOne.kt"))
        composeRule.onNodeWithTag("editor-tab-DraftOne.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { assertEquals("first draft 15", currentEditableEditorText()) }.isSuccess
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                String(Files.readAllBytes(firstFile), Charsets.UTF_8) == "first draft 15" &&
                    String(Files.readAllBytes(secondFile), Charsets.UTF_8) == "second draft 15"
            }.getOrDefault(false)
        }
        assertEquals("first draft 15", String(Files.readAllBytes(firstFile), Charsets.UTF_8))
        assertEquals("second draft 15", String(Files.readAllBytes(secondFile), Charsets.UTF_8))
    }

    @Test
    fun editorKeeps25TabsAndAutoSavesOldestBeforeOpening26th() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        (1..26).forEach { index ->
            Files.write(workspace.resolve("tab-$index.txt"), "tab content $index".toByteArray(Charsets.UTF_8))
        }
        recreateToFiles()
        // AstraCode starts on Screen.Files; wait for the real lazy file list to load.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-file-list").assertIsDisplayed() }.isSuccess
        }

        (1..25).forEach { index ->
            composeRule.onNodeWithTag("workspace-file-list")
                .performScrollToNode(hasTestTag("entry-tab-$index.txt"))
            composeRule.onNodeWithTag("entry-tab-$index.txt").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag("file-editor-input")
                        .assertTextContains("tab content $index", substring = true)
                }.isSuccess
            }
            composeRule.onNodeWithTag("editor-back").performClick()
        }

        composeRule.onNodeWithTag("workspace-file-list")
            .performScrollToNode(hasTestTag("entry-tab-1.txt"))
        composeRule.onNodeWithTag("entry-tab-1.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("tab content 1", substring = true)
            }.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("tab 1 autosaved draft")
        composeRule.onNodeWithTag("editor-back").performClick()

        composeRule.onNodeWithTag("workspace-file-list")
            .performScrollToNode(hasTestTag("entry-tab-26.txt"))
        composeRule.onNodeWithTag("entry-tab-26.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("tab content 26", substring = true)
            }.isSuccess
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            String(Files.readAllBytes(workspace.resolve("tab-1.txt")), Charsets.UTF_8) == "tab 1 autosaved draft"
        }
        composeRule.onAllNodesWithTag("editor-tab-close-tab-1.txt").assertCountEquals(0)
        assertEquals("tab 1 autosaved draft", String(Files.readAllBytes(workspace.resolve("tab-1.txt")), Charsets.UTF_8))
        assertEquals(26, (1..26).count { Files.isRegularFile(workspace.resolve("tab-$it.txt")) })
    }

    @Test
    fun workspaceEditorAutoSavesDraftWithoutPressingSave() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val file = workspace.resolve("autosave-sample.txt")
        Files.write(file, "before".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-autosave-sample.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-autosave-sample.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input").assertTextContains("before", substring = true)
            }.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("saved by autosave")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                String(Files.readAllBytes(file), Charsets.UTF_8) == "saved by autosave"
            }.getOrDefault(false)
        }
        assertEquals("saved by autosave", String(Files.readAllBytes(file), Charsets.UTF_8))
    }

    @Test
    fun staleWorkspaceAutosaveKeepsDraftAndNewerSameTimestampDiskBytes(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_ai_preferences",android.content.Context.MODE_PRIVATE)
        val oldAuto=prefs.getBoolean("editor_auto_save",true)
        val file=File(context.filesDir,"workspace/StaleEditor.kt")
        file.parentFile!!.mkdirs();file.writeText("val x=1")
        prefs.edit().putBoolean("editor_auto_save",true).commit()
        try{
            recreateToFiles()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag("entry-StaleEditor.kt").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithTag("entry-StaleEditor.kt").performClick()
            composeRule.waitUntil(10_000){runCatching{assertEquals("val x=1",currentEditableEditorText())}.isSuccess}
            val timestamp=Files.getLastModifiedTime(file.toPath())
            // Direct disk edit bypasses the adapter cache/listeners. Same size
            // and timestamp deliberately defeat metadata-only stale checks.
            file.writeText("val x=2");Files.setLastModifiedTime(file.toPath(),timestamp)
            composeRule.onNodeWithTag("file-editor-input").performTextReplacement("val x=3")
            composeRule.waitUntil(15_000){runCatching{composeRule.onNodeWithTag("editor-save-conflict").assertIsDisplayed()}.isSuccess}
            assertEquals("val x=2",file.readText())
            assertEquals("val x=3",currentEditableEditorText())
            // Explicit Save retries the exact check, not force overwrite.
            composeRule.onNodeWithTag("save-file-button").performClick()
            composeRule.waitUntil(15_000){composeRule.onAllNodesWithText("Could not save file: File 'StaleEditor.kt'",substring=true).fetchSemanticsNodes().isNotEmpty()}
            assertEquals("val x=2",file.readText())
            assertEquals("val x=3",currentEditableEditorText())
            // If the user restores exactly the reviewed base, an explicit Save
            // can succeed and clear the paused conflict normally.
            file.writeText("val x=1")
            composeRule.onNodeWithTag("save-file-button").performClick()
            composeRule.waitUntil(10_000){file.readText()=="val x=3"}
            composeRule.waitUntil(10_000){composeRule.onAllNodesWithTag("editor-save-conflict").fetchSemanticsNodes().isEmpty()}
        }finally{prefs.edit().putBoolean("editor_auto_save",oldAuto).commit()}
    }

    @Test
    fun dirtyWorkspaceQuickRunRefusesMutationButInAppCdRemainsAvailable(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_ai_preferences",android.content.Context.MODE_PRIVATE)
        val oldAuto=prefs.getBoolean("editor_auto_save",true)
        val file=File(context.filesDir,"workspace/DirtyTerminal.kt")
        file.parentFile!!.mkdirs();file.writeText("original")
        prefs.edit().putBoolean("editor_auto_save",false).commit()
        try{
            recreateToFiles()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag("entry-DirtyTerminal.kt").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithTag("entry-DirtyTerminal.kt").performClick()
            composeRule.waitUntil(10_000){runCatching{assertEquals("original",currentEditableEditorText())}.isSuccess}
            composeRule.onNodeWithTag("file-editor-input").performTextReplacement("unsaved draft")
            assertEquals("original",file.readText())
            composeRule.onNodeWithTag("open-editor-drawer-button").performClick()
            composeRule.onNodeWithContentDescription("Open terminal").performClick()
            // The terminal drawer opens the interactive Termux tab by default.
            // Select the actual Quick Run control before exercising its gate.
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithText("Quick Run").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithText("Quick Run").performClick()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag("terminal-command-input").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithTag("terminal-command-input").performTextReplacement("printf changed > DirtyTerminal.kt")
            composeRule.onNodeWithTag("terminal-run-command").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(10_000){composeRule.onAllNodesWithText("Save open drafts, finish recovery and leave Plan mode",substring=true).fetchSemanticsNodes().isNotEmpty()}
            assertEquals("original",file.readText())
            composeRule.onNodeWithTag("terminal-command-input").performTextReplacement("cd .")
            composeRule.onNodeWithTag("terminal-run-command").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(10_000){composeRule.onAllNodesWithText("$ cd .",substring=true).fetchSemanticsNodes().isNotEmpty()}
            assertEquals("original",file.readText())
        }finally{prefs.edit().putBoolean("editor_auto_save",oldAuto).commit()}
    }


    @Test
    fun quickRunStreamsActualOutputBeforeCancelAndKeepsCompoundCdOneShot(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val root=File(context.filesDir,"workspace").canonicalFile
        val child=File(root,"quick-live-folder").apply{mkdirs()}
        val fixture=File(root,"QuickLive.kt").apply{writeText("val fixture = 1")}
        val prefs=context.getSharedPreferences("astracode_ai_preferences",android.content.Context.MODE_PRIVATE)
        val oldPlan=prefs.getBoolean("chat-plan-private",false)
        prefs.edit().putBoolean("chat-plan-private",false).commit()
        fun console()=composeRule.onNodeWithTag("terminal-output").fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString("\n"){it.text}
        fun run(command:String){
            composeRule.onNodeWithTag("terminal-command-input").performTextReplacement(command)
            composeRule.onNodeWithTag("terminal-run-command").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        }
        fun completed(text:String){
            composeRule.waitUntil(15_000){
                runCatching{console().contains(text)&&composeRule.onNodeWithTag("terminal-run-command").assertIsEnabled().let{true}}.getOrDefault(false)
            }
        }
        try{
            recreateToFiles()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag("entry-QuickLive.kt").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithTag("entry-QuickLive.kt").performClick()
            composeRule.waitUntil(10_000){runCatching{assertEquals(fixture.readText(),currentEditableEditorText())}.isSuccess}
            composeRule.onNodeWithTag("open-editor-drawer-button").performClick()
            composeRule.onNodeWithContentDescription("Open terminal").performClick()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithText("Quick Run").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithText("Quick Run").performClick()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag("terminal-command-input").assertIsDisplayed()}.isSuccess}
            run("cd quick-live-folder && pwd")
            completed(child.canonicalPath)
            run("printf 'CWD:%s\\n' \"\$PWD\"")
            completed("CWD:"+root.canonicalPath+"\n")
            // Markers are not present in the echoed command: only actual process
            // output can satisfy this wait before the delayed final marker.
            run("printf 'LIVE_%s\\n' FIRST; printf 'ERR_%s\\n' FIRST >&2; sleep 10; printf 'LIVE_%s\\n' LAST")
            composeRule.waitUntil(8_000){runCatching{console().contains("LIVE_FIRST")&&console().contains("ERR_FIRST")}.getOrDefault(false)}
            composeRule.onNodeWithTag("terminal-run-command").assertIsNotEnabled()
            assertTrue(!console().contains("LIVE_LAST"))
            composeRule.onNodeWithTag("terminal-cancel-quick").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            completed("[command cancelled; partial output retained]")
            assertTrue(console().contains("LIVE_FIRST")&&console().contains("ERR_FIRST"))
            assertTrue(!console().contains("LIVE_LAST"))
            run("printf 'END_%s\\n' ONCE; printf 'ERR_%s\\n' DONE >&2")
            completed("ERR_DONE")
            val final=console()
            assertEquals(1,Regex("END_ONCE").findAll(final).count())
            assertEquals(1,Regex("ERR_DONE").findAll(final).count())
        }finally{prefs.edit().putBoolean("chat-plan-private",oldPlan).commit()}
    }


    @Test
    fun managedWorkspaceCannotBeMistakenForExternalSyncDestination(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val preferences=context.getSharedPreferences("astracode_workspace",android.content.Context.MODE_PRIVATE)
        val privateCopy=File(context.filesDir,"workspace/index.html")
        privateCopy.parentFile?.mkdirs()
        privateCopy.writeText("Private copy must remain intact")
        composeRule.onNodeWithTag("bottom-nav-editor").performClick()
        composeRule.onNodeWithTag("home-new-project").performScrollTo().performClick()
        composeRule.onNodeWithTag("project-framework").performScrollTo().performClick()
        composeRule.onNodeWithTag("starter-WEB").performScrollTo().performClick()
        composeRule.onNodeWithTag("workspace-create-name").performTextInput("Managed mirror safety")
        composeRule.onNodeWithTag("workspace-create-confirm").performClick()
        composeRule.waitUntil(10_000){
            preferences.getString("active_workspace_id",null)?.startsWith("managed-")==true&&
                composeRule.onAllNodesWithTag("workspace-create-name").fetchSemanticsNodes().isEmpty()
        }
        val managed=File(context.filesDir,"named-workspaces/"+preferences.getString("active_workspace_id",null)+"/index.html")
        val before=managed.readText()
        val linksBefore=preferences.getString("workspace_sync_links",null)
        composeRule.onNodeWithTag("bottom-nav-files").performClick()
        composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithContentDescription("Inspect index.html").assertIsDisplayed()}.isSuccess}
        composeRule.onNodeWithContentDescription("Inspect index.html").performClick()
        composeRule.onNodeWithText("Sync").performScrollTo().performClick()
        composeRule.waitUntil(10_000){
            composeRule.onAllNodesWithText("App-managed projects are not external folders",substring=true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("sync-app-to-external").assertDoesNotExist()
        composeRule.onNodeWithTag("sync-external-to-app").assertDoesNotExist()
        assertEquals("Private copy must remain intact",privateCopy.readText())
        assertEquals(before,managed.readText())
        assertEquals(linksBefore,preferences.getString("workspace_sync_links",null))
    }

    @Test
    fun syncFolderPickerReviewsEveryOpenWorkspaceDraftBeforeLaunching(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_ai_preferences",android.content.Context.MODE_PRIVATE)
        val oldAuto=prefs.getBoolean("editor_auto_save",true)
        val workspace=File(context.filesDir,"workspace")
        workspace.mkdirs()
        val dirty=workspace.resolve("PickerDraft.txt")
        val other=workspace.resolve("PickerTarget.txt")
        dirty.writeText("original");other.writeText("target")
        prefs.edit().putBoolean("editor_auto_save",false).commit()
        try{
            recreateToFiles()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag("entry-PickerDraft.txt").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithTag("entry-PickerDraft.txt").performClick()
            composeRule.waitUntil(10_000){runCatching{assertEquals("original",currentEditableEditorText())}.isSuccess}
            composeRule.onNodeWithTag("file-editor-input").performTextReplacement("unsaved draft")
            composeRule.onNodeWithTag("editor-back").performClick()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithContentDescription("Inspect PickerTarget.txt").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithContentDescription("Inspect PickerTarget.txt").performClick()
            composeRule.onNodeWithText("Sync").performScrollTo().performClick()
            composeRule.onNodeWithTag("sync-add-external-folder").assertIsDisplayed().performClick()
            // The dirty file is a separate open editor tab, not the selected
            // inspector target. No DocumentsProvider access is needed:
            // the review must appear before launching the picker.
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithText("Discard unsaved changes?").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithText("Keep editing").performClick()
            assertEquals("original",dirty.readText())
            assertEquals("target",other.readText())
            composeRule.onNodeWithTag("entry-PickerDraft.txt").performClick()
            composeRule.waitUntil(10_000){runCatching{assertEquals("unsaved draft",currentEditableEditorText())}.isSuccess}
        }finally{prefs.edit().putBoolean("editor_auto_save",oldAuto).commit()}
    }


    @Test
    fun extensionlessNewFilesBecomeTxtAndInspectorShowsReadableFormat() {
        composeRule.onNodeWithTag("workspace-create-menu-button").performClick()
        composeRule.onNodeWithTag("new-file-button").performClick()
        composeRule.onNodeWithTag("new-file-name-input").performTextInput("my file (1)")
        composeRule.onNodeWithTag("confirm-create-file").performClick()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val savedFile = context.filesDir.toPath().resolve("workspace/my file (1).txt")
        composeRule.waitUntil(timeoutMillis = 10_000) { Files.isRegularFile(savedFile) }
        val editor = composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { editor.assertIsDisplayed() }.isSuccess
        }

        val expectedText = "This is a plain text file."
        editor.performTextInput(expectedText)
        composeRule.onNodeWithTag("save-file-button").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                String(Files.readAllBytes(savedFile), Charsets.UTF_8) == expectedText
            }.getOrDefault(false)
        }
        assertEquals(expectedText, String(Files.readAllBytes(savedFile), Charsets.UTF_8))

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithText("my file (1).txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithContentDescription("Inspect my file (1).txt").performClick()
        composeRule.onNodeWithText("txt file (text file)").assertIsDisplayed()
    }

    @Test
    fun recreatingActivityDoesNotShowCancellationAsFolderLoadFailure() {
        recreateToFiles()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Could not load folder", substring = true)
            .assertCountEquals(0)
    }

    @Test
    fun savedFilesManagerOffersFilePickerAndPersistentBookmarkArea() {
        composeRule.onNodeWithTag("manage-saved-documents-button").performClick()
        composeRule.onNodeWithText("No files saved yet. Choose a file to add one.")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("choose-standalone-file-button").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Files stay here until you remove them. Removing a bookmark only removes AstraCode's access; it does not delete the original file.",
        ).assertIsDisplayed()
    }

    @Test
    fun workspaceManagerShowsPrivateWorkspaceAndAddFolderAction() {
        composeRule.onNodeWithContentDescription("Manage workspaces").performClick()
        composeRule.onNodeWithText("Saved workspaces").assertIsDisplayed()
        composeRule.onNodeWithTag("private-workspace-bookmark").assertIsDisplayed()
        composeRule.onNodeWithText("Add folder").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Removing a folder only removes its access from AstraCode; it does not delete its files.",
            substring = true,
        ).assertIsDisplayed()
    }

    @Test
    fun workspacePickerAndPrivateWorkspaceEntryAreAvailable() {
        composeRule.onNodeWithContentDescription("Add workspace folder").assertIsDisplayed()
        composeRule.onNodeWithText("Private app workspace").assertIsDisplayed()
        composeRule.onNodeWithTag("open-standalone-file-button").assertIsDisplayed()
        composeRule.onNodeWithTag("manage-saved-documents-button").assertIsDisplayed()
    }

    @Test
    fun appLaunchesIntoEditorAndKeepsFileManagementAccessible() {
        composeRule.activityRule.scenario.recreate()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithTag("editor-welcome-screen").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithText("Welcome back", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("bottom-nav-files").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithText("A clean workspace.").assertIsDisplayed() }.isSuccess
        }

        composeRule.onNodeWithTag("bottom-nav-editor").performClick()
        composeRule.onNodeWithTag("editor-welcome-screen").assertIsDisplayed()
    }

    @Test
    fun projectAndConversationShareComposerAndDraft() {
        composeRule.onNodeWithTag("bottom-nav-editor").performClick()
        composeRule.onNodeWithTag("home-new-project").performScrollTo().performClick()
        composeRule.onNodeWithTag("workspace-create-name").performTextInput("ChatSite")
        composeRule.onNodeWithTag("create-with-chat").performClick()
        composeRule.onNodeWithTag("workspace-create-confirm").performClick()
        composeRule.waitUntil(15000) {
            runCatching { composeRule.onNodeWithTag("ai-chat-composer").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("ai-chat-composer").assertIsDisplayed()
        composeRule.onNodeWithTag("ai-chat-composer").performTextInput("Shared draft")
        composeRule.onNodeWithText("Switch to chat").assertDoesNotExist()
        composeRule.onNodeWithText("Shared draft").assertIsDisplayed()
        composeRule.onNodeWithTag("ai-chat-composer").assertIsDisplayed()
    }


    @Test
    fun ordinaryBuildAndToolchainsCanReviewExactFrameworkPlanWithoutAutoExecuting() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspacePrefs = context.getSharedPreferences("astracode_workspace", android.content.Context.MODE_PRIVATE)
        val prefs = context.getSharedPreferences("astracode_ai_preferences", android.content.Context.MODE_PRIVATE)
        val network = com.astracode.connectors.AstraOfflineNetwork
        val previousOffline = network.enabled
        val oldShellDisabled = prefs.getBoolean("chat-shell-disabled", false)
        var projectToolKey: String? = null
        try {
            network.setOffline(context, false)
            prefs.edit().putBoolean("chat-shell-disabled", false).commit()
            composeRule.onNodeWithTag("bottom-nav-editor").performClick()
            composeRule.onNodeWithTag("home-new-project").performScrollTo().performClick()
            composeRule.onNodeWithTag("project-framework").performScrollTo().performClick()
            composeRule.onNodeWithTag("framework-option-flutter").performScrollTo().performClick()
            composeRule.onNodeWithTag("workspace-create-name").performScrollTo().performTextInput("Flutter review")
            composeRule.onNodeWithTag("workspace-create-confirm").performClick()
            composeRule.waitUntil(15_000) {
                workspacePrefs.getString("active_workspace_id", "").orEmpty().startsWith("managed-") &&
                    runCatching { composeRule.onNodeWithTag("editor-welcome-screen").assertIsDisplayed() }.isSuccess
            }
            val id = requireNotNull(workspacePrefs.getString("active_workspace_id", null))
            val key = "chat-tools-$id"
            projectToolKey = key
            prefs.edit().putStringSet(key, setOf(ChatTool.TERMINAL.name)).commit()
            val root = File(context.filesDir, "named-workspaces/$id")
            val original = root.listFiles()!!.associate { it.name to it.readText() }
            assertEquals(setOf(PROJECT_META_PATH, "README.md"), original.keys)
            // The home menu is the simplified More sheet; use the actual
            // visible Build card rather than an editor-only drawer shortcut.
            composeRule.onNodeWithTag("home-build-status").performScrollTo().assertIsDisplayed()
                .assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(15_000) {
                composeRule.onAllNodesWithTag("core-framework-initialize").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("core-framework-initialize").performScrollTo().assertIsEnabled().performClick()
            composeRule.waitUntil(15_000) {
                composeRule.onAllNodesWithText("Generate from external tooling?").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("flutter create --project-name astrademo .", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Decline").performClick()
            composeRule.waitUntil(15_000) {
                runCatching {
                    composeRule.onNodeWithTag("core-framework-result").assertTextContains("Framework initialization declined", substring = true)
                }.isSuccess
            }
            assertEquals(original, root.listFiles()!!.associate { it.name to it.readText() })
            composeRule.waitUntil(15_000) {
                runCatching { composeRule.onNodeWithTag("studio-TOOLS").assertIsEnabled() }.isSuccess
            }
            // The direct Toolchains route also exposes the selected plan,
            // but cannot run an external initializer in strict offline mode.
            network.setOffline(context, true)
            composeRule.onNodeWithTag("studio-TOOLS").performClick()
            composeRule.waitUntil(15_000) {
                composeRule.onAllNodesWithTag("core-framework-initialize").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("core-framework-initialize").performScrollTo().assertIsNotEnabled()
            composeRule.onNodeWithText("AstraOffline is on.", substring = true).performScrollTo().assertIsDisplayed()
            assertEquals(original, root.listFiles()!!.associate { it.name to it.readText() })
        } finally {
            prefs.edit().putBoolean("chat-shell-disabled", oldShellDisabled).apply {
                projectToolKey?.let { remove(it) }
            }.commit()
            network.setOffline(context, previousOffline)
        }
    }

    @Test
    fun projectDropdownsPersistCustomStackAndTargetWithoutWrongStarter() {
        composeRule.onNodeWithTag("bottom-nav-editor").performClick()
        composeRule.onNodeWithTag("home-new-project").performScrollTo().performClick()
        composeRule.onNodeWithTag("project-framework").performScrollTo().performClick()
        // All bundled and custom choices are within a real dropdown menu.
        composeRule.onNodeWithTag("starter-WEB").assertExists()
        composeRule.onNodeWithTag("framework-option-other").performScrollTo().performClick()
        val customFramework = composeRule.onNodeWithTag("project-custom-framework")
        customFramework.performScrollTo().performTextInput("Custom framework")
        // Finish the real input with its Done action. The project form title
        // is only mounted once the actual IME inset is zero; waiting for it
        // avoids scrolling against the focused field's relocation request.
        customFramework.performImeAction()
        composeRule.waitUntil(5_000) {
            runCatching { composeRule.onNodeWithText("Scaffold a new project with your preferred stack")
                .assertIsDisplayed() }.isSuccess
        }
        customFramework.performScrollTo().assertTextContains("Custom framework")
        composeRule.onNodeWithTag("project-language").performScrollTo().assertIsDisplayed()
            .assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithTag("project-language-option-python").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("project-language-option-python").performScrollTo().assertIsDisplayed()
            .assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("project-target").performScrollTo().assertIsDisplayed()
            .assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithTag("project-target-option-embedded").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("project-target-option-embedded").performScrollTo().assertIsDisplayed()
            .assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Planning-only project", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-create-name").performScrollTo().performTextInput("Custom stack")
        composeRule.onNodeWithTag("workspace-create-confirm").performClick()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("astracode_workspace", android.content.Context.MODE_PRIVATE)
        composeRule.waitUntil(10_000) {
            preferences.getString("active_workspace_id", null)?.startsWith("managed-") == true &&
                composeRule.onAllNodesWithTag("workspace-create-name").fetchSemanticsNodes().isEmpty()
        }
        val project = File(context.filesDir, "named-workspaces/" + preferences.getString("active_workspace_id", null))
        val meta = org.json.JSONObject(File(project, "astracode-project.json").readText())
        assertEquals("Custom framework", meta.getString("framework"))
        assertEquals("Python", meta.getString("language"))
        assertEquals("Embedded / IoT", meta.getString("target"))
        assertEquals("EMPTY", meta.getString("starter"))
        assertEquals(false, meta.getBoolean("bundledStarter"))
        assertTrue(File(project, "README.md").readText().contains("does not yet contain generated framework code"))
        assertTrue(!File(project, "index.html").exists())
        assertTrue(!File(project, "app/build.gradle.kts").exists())
    }

    @Test
    fun declinedProjectSwitchKeepsSetupOptionsAndCanRetryWithoutLosingDraft() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("astracode_ai_preferences", android.content.Context.MODE_PRIVATE)
        val workspacePrefs = context.getSharedPreferences("astracode_workspace", android.content.Context.MODE_PRIVATE)
        val oldAuto = prefs.getBoolean("editor_auto_save", true)
        val file = File(context.filesDir, "workspace/CreationDraft.txt")
        file.parentFile?.mkdirs()
        file.writeText("original")
        prefs.edit().putBoolean("editor_auto_save", false).commit()
        try {
            recreateToFiles()
            composeRule.waitUntil(10_000) { runCatching {
                composeRule.onNodeWithTag("entry-CreationDraft.txt").assertIsDisplayed()
            }.isSuccess }
            composeRule.onNodeWithTag("entry-CreationDraft.txt").performClick()
            composeRule.waitUntil(10_000) { runCatching { assertEquals("original", currentEditableEditorText()) }.isSuccess }
            composeRule.onNodeWithTag("file-editor-input").performTextReplacement("unsaved project draft")
            composeRule.onNodeWithTag("editor-back").performClick()
            composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
            composeRule.onNodeWithTag("workspace-tree-create-workspace").performClick()
            composeRule.onNodeWithTag("project-framework").performScrollTo().performClick()
            composeRule.onNodeWithTag("starter-WEB").performScrollTo().performClick()
            val projectName = composeRule.onNodeWithTag("workspace-create-name")
            projectName.performScrollTo().performTextInput("Retry project")
            projectName.assertIsFocused().assertTextContains("Retry project")
            // Done must release the actual dialog field's focus. The IME may
            // animate asynchronously; the decorative subtitle is not a
            // reliable synchronization signal for this focused input.
            projectName.performImeAction()
            projectName.assertIsNotFocused().assertTextContains("Retry project")
            // Re-enter editing to exercise the other real keyboard path:
            // the pinned Options control is usable without first pressing Done.
            projectName.performScrollTo().assertIsDisplayed().performClick()
            projectName.assertIsFocused()
            val optionsRow = composeRule.onNodeWithTag("project-options")
            optionsRow.assertIsDisplayed().assertHasClickAction()
            assertEquals("Collapsed", optionsRow.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            // Capture both nodes together, then read their clipped bounds
            // on the UI thread in the same layout frame. Separate synchronized
            // lookups can straddle an inset/IME transition, especially on API36.
            val geometry = composeRule.onAllNodes(
                hasTestTag("project-options") or hasTestTag("project-form-scroll")
            ).fetchSemanticsNodes()
            assertEquals(2, geometry.size)
            val buttonNode = geometry.single { it.config[SemanticsProperties.TestTag] == "project-options" }
            val viewportNode = geometry.single { it.config[SemanticsProperties.TestTag] == "project-form-scroll" }
            val (buttonBounds, viewportBounds) = composeRule.runOnIdle {
                buttonNode.boundsInRoot to viewportNode.boundsInRoot
            }
            assertTrue("Options must remain above the scrolling form: button=$buttonBounds viewport=$viewportBounds",
                buttonBounds.width > 0f && buttonBounds.height > 0f &&
                    viewportBounds.width > 0f && viewportBounds.height > 0f &&
                    buttonBounds.bottom <= viewportBounds.top + 1f)
            optionsRow.performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("project-create-ignore").fetchSemanticsNodes().isNotEmpty()
            }
            projectName.assertIsNotFocused().assertTextContains("Retry project")
            assertEquals("Expanded", optionsRow.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            val ignoreOption = composeRule.onNodeWithTag("project-create-ignore")
            ignoreOption.performScrollTo().assertIsDisplayed().performClick()
            assertEquals(androidx.compose.ui.state.ToggleableState.On,
                ignoreOption.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
            composeRule.onNodeWithTag("create-with-chat").performClick()
            composeRule.onNodeWithTag("workspace-create-confirm").performClick()
            composeRule.waitUntil(10_000) {
                runCatching { composeRule.onNodeWithText("Discard unsaved changes?").assertIsDisplayed() }.isSuccess
            }
            composeRule.onNodeWithText("Keep editing").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("Discard unsaved changes?").fetchSemanticsNodes().isEmpty() &&
                    composeRule.onAllNodesWithTag("workspace-create-name").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("workspace-create-name").performScrollTo().assertTextContains("Retry project")
            composeRule.onNodeWithTag("project-framework").performScrollTo().assertTextContains("HTML5 / CSS (static website)")
            composeRule.onNodeWithTag("project-create-ignore").performScrollTo()
            assertEquals(androidx.compose.ui.state.ToggleableState.On,
                composeRule.onNodeWithTag("project-create-ignore").fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
            assertEquals(androidx.compose.ui.state.ToggleableState.On,
                composeRule.onNodeWithTag("create-with-chat").fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
            assertEquals("original", file.readText())
            assertEquals("private", workspacePrefs.getString("active_workspace_id", "private"))

            // Retry the very same form after explicit confirmation.
            composeRule.onNodeWithTag("workspace-create-confirm").performClick()
            composeRule.onNodeWithText("Discard changes").performClick()
            composeRule.waitUntil(15_000) {
                workspacePrefs.getString("active_workspace_id", "").orEmpty().startsWith("managed-") &&
                    runCatching { composeRule.onNodeWithTag("ai-chat-composer").assertIsDisplayed() }.isSuccess
            }
            val root = File(context.filesDir, "named-workspaces/" + workspacePrefs.getString("active_workspace_id", ""))
            assertTrue(File(root, "index.html").isFile)
            assertEquals(PROJECT_DEFAULT_IGNORE, File(root, ".gitignore").readText())
            assertEquals("original", file.readText())
        } finally { prefs.edit().putBoolean("editor_auto_save", oldAuto).commit() }
    }

    @Test
    fun switchingFromStandaloneDocumentToPrivateProjectClosesOnlyActiveBookmark() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("astracode_workspace", android.content.Context.MODE_PRIVATE)
        val network = com.astracode.connectors.AstraOfflineNetwork
        val oldOffline = network.enabled
        val root = File(context.cacheDir, "preview-apks").also { it.mkdirs() }
        val document = File.createTempFile("switch-document-", ".txt", root)
        val managedId = "managed-" + java.util.UUID.randomUUID().toString()
        val managed = File(context.filesDir, "named-workspaces/$managedId").also { it.mkdirs() }
        try {
            document.writeText("standalone content")
            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".previewfiles", document)
            network.setOffline(context, false)
            prefs.edit()
                .putString("named_workspaces", org.json.JSONArray().put(org.json.JSONObject().put("id", managedId).put("name", "Saved managed")).toString())
                .putString("active_workspace_id", managedId)
                .putString("saved_document_uris", org.json.JSONArray().put(uri.toString()).toString())
                .putString("active_document_uri", uri.toString()).commit()
            composeRule.activityRule.scenario.recreate()
            composeRule.waitUntil(10_000) {
                runCatching { assertEquals("standalone content", currentEditableEditorText()) }.isSuccess
            }
            // An open standalone editor intentionally hides bottom tabs.
            // Its top-bar workspace explorer exposes the real project switch.
            composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed()
                .assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(10_000) {
                runCatching { composeRule.onNodeWithTag("workspace-tree-workspace-private").assertIsDisplayed() }.isSuccess
            }
            composeRule.onNodeWithTag("workspace-tree-workspace-private").assertIsDisplayed()
                .assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(10_000) {
                prefs.getString("active_workspace_id", "") == "private" &&
                    prefs.getString("active_document_uri", null) == null
            }
            assertEquals("standalone content", document.readText())
            assertEquals(uri.toString(), org.json.JSONArray(prefs.getString("saved_document_uris", "[]")).getString(0))
            assertTrue(managed.isDirectory)
        } finally {
            prefs.edit().remove("active_document_uri").remove("saved_document_uris").commit()
            network.setOffline(context, oldOffline)
            document.delete()
        }
    }

    private val captureWorkspaceScreens: Boolean
        get() = InstrumentationRegistry.getArguments().getString("captureWorkspaceScreens") == "true"

    /** Only enabled by the explicit screenshot invocation on the empty CI emulator.
     * Compare the current Activity's committed pixels with the physical screen. A
     * Compose semantics tree alone can be ahead of the display after wm size or
     * navigation, producing a correctly sized but stale/partially composed PNG. */
    private data class RenderedWindow(
        val pixels: android.graphics.Bitmap,
        val bounds: android.graphics.Rect,
        val widthDp: Int,
    )

    private fun focusedCaptureWindow(name: String): android.view.Window {
        val activityWindow = composeRule.activity.window
        var selected: android.view.Window? = null
        fun dialogWindow(view: android.view.View): android.view.Window? {
            if (view is androidx.compose.ui.window.DialogWindowProvider) return view.window
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) {
                    dialogWindow(view.getChildAt(index))?.let { return it }
                }
            }
            return null
        }
        // Espresso selects the real focused root. In particular, the project
        // tree is a full-screen Compose Dialog with its own surface; comparing
        // against the obscured Activity buffer would reject correct pixels.
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isRoot())
            .check { view, missing ->
                if (missing != null) throw missing
                val root = requireNotNull(view).rootView
                selected = if (root === activityWindow.decorView) activityWindow else dialogWindow(root)
            }
        val window = requireNotNull(selected) { "Focused screenshot root has no application Window" }
        check((window !== activityWindow) == (name in setOf("project-tree", "build", "preview"))) {
            "Unexpected focused window for $name"
        }
        return window
    }

    private fun committedWindow(window: android.view.Window): RenderedWindow? {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val decor = window.decorView
        val frame = java.util.concurrent.CountDownLatch(1)
        val callback = Runnable { frame.countDown() }
        instrumentation.runOnMainSync {
            check(android.os.Build.VERSION.SDK_INT >= 29 && decor.isHardwareAccelerated) {
                "Screenshot fixture requires a hardware-rendered Android 10+ emulator"
            }
            decor.viewTreeObserver.registerFrameCommitCallback(callback)
            decor.postInvalidateOnAnimation()
        }
        if (!frame.await(1, java.util.concurrent.TimeUnit.SECONDS)) {
            instrumentation.runOnMainSync {
                if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.unregisterFrameCommitCallback(callback)
            }
            return null
        }
        val copied = java.util.concurrent.CountDownLatch(1)
        var result = android.view.PixelCopy.ERROR_UNKNOWN
        var pixels: android.graphics.Bitmap? = null
        val bounds = android.graphics.Rect()
        var widthDp = 0
        instrumentation.runOnMainSync {
            if (decor.width > 0 && decor.height > 0) {
                val location = IntArray(2)
                decor.getLocationOnScreen(location)
                widthDp = decor.resources.configuration.screenWidthDp
                bounds.set(location[0], location[1], location[0] + decor.width, location[1] + decor.height)
                val target = android.graphics.Bitmap.createBitmap(
                    decor.width, decor.height, android.graphics.Bitmap.Config.ARGB_8888
                )
                pixels = target
                android.view.PixelCopy.request(window, target, { code ->
                    result = code
                    copied.countDown()
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            } else {
                copied.countDown()
            }
        }
        // If the copy is still in flight, fail instead of recycling a bitmap
        // that the renderer may still be writing. This fixture is a single run.
        check(copied.await(1, java.util.concurrent.TimeUnit.SECONDS)) { "Window pixel copy timed out" }
        val bitmap = pixels ?: return null
        if (result != android.view.PixelCopy.SUCCESS) {
            bitmap.recycle()
            return null
        }
        return RenderedWindow(bitmap, bounds, widthDp)
    }

    private fun matchesCommittedWindow(screen: android.graphics.Bitmap, window: RenderedWindow): Boolean {
        val pixels = window.pixels
        val bounds = window.bounds
        if (bounds.left < 0 || bounds.top < 0 || bounds.right > screen.width ||
            bounds.bottom > screen.height || pixels.width != bounds.width() || pixels.height != bounds.height() ||
            bounds.width() * bounds.height() * 10L < screen.width * screen.height * 7L) return false
        fun near(first: Int, second: Int): Boolean =
            kotlin.math.abs(android.graphics.Color.red(first) - android.graphics.Color.red(second)) <= 12 &&
                kotlin.math.abs(android.graphics.Color.green(first) - android.graphics.Color.green(second)) <= 12 &&
                kotlin.math.abs(android.graphics.Color.blue(first) - android.graphics.Color.blue(second)) <= 12
        var samples = 0
        var matches = 0
        var detailSamples = 0
        var detailMatches = 0
        // Ignore system-bar overlays; sample actual application pixels including
        // distinctive light text/icons so matching dark backgrounds is not enough.
        for (row in 6..73) {
            val y = row * pixels.height / 80
            for (column in 1..47) {
                val x = column * pixels.width / 48
                val current = pixels.getPixel(x, y)
                val same = near(current, screen.getPixel(x + bounds.left, y + bounds.top))
                samples++
                if (same) matches++
                if (maxOf(android.graphics.Color.red(current), android.graphics.Color.green(current),
                        android.graphics.Color.blue(current)) > 90) {
                    detailSamples++
                    if (same) detailMatches++
                }
            }
        }
        return samples > 0 && detailSamples >= 16 &&
            matches * 100 >= samples * 95 && detailMatches * 100 >= detailSamples * 88
    }

    private fun renderedStarterPage(screen: android.graphics.Bitmap, viewport: android.graphics.Rect): Boolean {
        if (viewport.left < 0 || viewport.top < 0 || viewport.right > screen.width ||
            viewport.bottom > screen.height || viewport.width() <= 0 || viewport.height() <= 0) return false
        // The actual local fixture's CSS sets #0d131d behind #e7edf7 heading text.
        // Require both painted background and light text inside the WebView,
        // not simply a non-black system bar or the surrounding AstraCode shell.
        var samples = 0
        var background = 0
        var foreground = 0
        for (y in viewport.top until viewport.bottom step 4) {
            for (x in viewport.left until viewport.right step 4) {
                val pixel = screen.getPixel(x, y)
                val red = android.graphics.Color.red(pixel)
                val green = android.graphics.Color.green(pixel)
                val blue = android.graphics.Color.blue(pixel)
                samples++
                if (kotlin.math.abs(red - 13) <= 8 && kotlin.math.abs(green - 19) <= 8 &&
                    kotlin.math.abs(blue - 29) <= 8) background++
                if (red >= 180 && green >= 190 && blue >= 200) foreground++
            }
        }
        return samples > 0 && background * 2 > samples && foreground >= 24
    }

    private fun captureWorkspaceScreen(
        name: String,
        expectedSize: Pair<Int, Int> = 864 to 1536,
        webViewport: android.graphics.Rect? = null,
    ) {
        if (!captureWorkspaceScreens) return
        composeRule.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetWindow = focusedCaptureWindow(name)
        val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
        var previous: RenderedWindow? = null
        try {
            do {
                val window = committedWindow(targetWindow)
                if (window == null) {
                    previous?.pixels?.recycle()
                    previous = null
                    continue
                }
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                try {
                    // Require both physical dimensions and Android's live
                    // configuration to have switched between phone and expanded.
                    val correctlySized = (window.widthDp >= 600) == (expectedSize.first >= 1200) &&
                        (targetWindow !== composeRule.activity.window ||
                            (window.bounds.left == 0 && window.pixels.width == expectedSize.first))
                    val matches = bitmap != null && bitmap.width == expectedSize.first &&
                        bitmap.height == expectedSize.second && correctlySized &&
                        matchesCommittedWindow(bitmap, window) &&
                        (webViewport == null || renderedStarterPage(bitmap, webViewport))
                    val settled = matches && bitmap != null &&
                        previous?.let { matchesCommittedWindow(bitmap, it) } == true
                    previous?.pixels?.recycle()
                    previous = if (matches) window else null
                    if (settled && bitmap != null) {
                        val directory = requireNotNull(instrumentation.targetContext.getExternalFilesDir(null))
                        File(directory, "$name.png").outputStream().use {
                            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                        }
                        return
                    }
                } finally {
                    bitmap?.recycle()
                    if (previous !== window) window.pixels.recycle()
                }
            } while (android.os.SystemClock.elapsedRealtime() < deadline)
        } finally {
            previous?.pixels?.recycle()
        }
        error("No two consecutive current rendered frames for $name at ${expectedSize.first}x${expectedSize.second}")
    }

    private fun captureWideWorkspaceEditor(): Throwable? {
        if (!captureWorkspaceScreens) return null
        // The screenshot workflow runs on an isolated AVD at 320 dpi. Never
        // change a real user's display, even if a capture argument is supplied.
        check(android.os.Build.HARDWARE in setOf("ranchu", "goldfish")) {
            "Wide screenshots require an Android emulator"
        }
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(command: String): String =
            android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
                .bufferedReader().use { it.readText() }
        fun hasOverride(width: Int, height: Int): Boolean =
            shell("wm size").lineSequence().any { it.trim() == "Override size: ${width}x${height}" }
        fun resize(width: Int, height: Int) {
            shell("wm size ${width}x${height}")
            check(hasOverride(width, height)) { "Emulator display override did not apply" }
        }
        check(hasOverride(864, 1536)) { "Unexpected initial screenshot emulator size" }
        val wideFailure = try {
            runCatching {
                resize(1514, 1536)
                composeRule.waitUntil(10_000) {
                    runCatching {
                        composeRule.onNodeWithTag("workspace-tree-title").assertIsDisplayed().assertTextEquals("Explorer")
                        composeRule.onNodeWithTag("workspace-tree-file-index.html").assertIsDisplayed()
                        composeRule.onNodeWithTag("editor-layout-button").assertIsDisplayed()
                        composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed()
                            .assertTextContains("Hello from AstraCode", substring = true)
                        val tree = composeRule.onNodeWithTag("workspace-tree-list").fetchSemanticsNode().boundsInRoot
                        val editor = composeRule.onNodeWithTag("file-editor-input").fetchSemanticsNode().boundsInRoot
                        assertTrue("Wide explorer and editor must be separate panes",
                            tree.right <= editor.left + 1f || editor.right <= tree.left + 1f)
                    }.isSuccess
                }
                captureWorkspaceScreen("wide", 1514 to 1536)
            }.exceptionOrNull()
        } finally {
            // Restore the known original viewport even if wide adaptation fails.
            resize(864, 1536)
        }
        composeRule.waitUntil(10_000) {
            runCatching {
                composeRule.onAllNodesWithTag("workspace-tree-title").assertCountEquals(0)
                composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed()
                    .assertTextContains("Hello from AstraCode", substring = true)
            }.isSuccess
        }
        captureWorkspaceScreen("editor-restored", 864 to 1536)
        // If adaptation failed but the real portrait viewport was restored,
        // continue other independent captures. The test still fails at the end.
        return wideFailure
    }

    @Test
    fun webStarterCanBeFilteredAndRecoveryOpensWhileEditing() {
        composeRule.onNodeWithTag("bottom-nav-editor").performClick()
        composeRule.onNodeWithTag("home-new-project").performScrollTo().performClick()
        composeRule.onNodeWithTag("project-framework").performScrollTo().performClick()
        composeRule.onNodeWithTag("starter-WEB").performScrollTo().performClick()
        val nameField=composeRule.onNodeWithTag("workspace-create-name")
        nameField.performTextInput("x".repeat(81))
        composeRule.onNodeWithTag("workspace-create-confirm").assertIsNotEnabled()
        nameField.performTextReplacement("Site")
        composeRule.onNodeWithTag("workspace-create-confirm").assertIsEnabled().performClick()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("astracode_workspace", android.content.Context.MODE_PRIVATE)
        composeRule.waitUntil(10_000) {
            preferences.getString("active_workspace_id", null)?.startsWith("managed-") == true &&
                composeRule.onAllNodesWithTag("workspace-create-name").fetchSemanticsNodes().isEmpty()
        }
        val project = File(context.filesDir, "named-workspaces/" + preferences.getString("active_workspace_id", null))
        assertTrue("Expected starter stylesheet", File(project, "style.css").isFile)
        assertTrue("Expected starter page", File(project, "index.html").isFile)
        val setup = org.json.JSONObject(File(project, "astracode-project.json").readText())
        assertEquals("WEB", setup.getString("starter"))
        assertEquals("Site", setup.getString("initialProjectName"))
        assertTrue(File(project,"index.html").readText().contains("<title>Site</title>"))
        assertEquals("HTML / CSS", setup.getString("language"))
        assertEquals("Web browser", setup.getString("target"))
        composeRule.onNodeWithTag("home-active-workspace").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("home-active-workspace").assertTextContains("Site", substring = false)
        captureWorkspaceScreen("home-project")
        composeRule.onNodeWithTag("bottom-nav-files").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("App-managed workspace").assertIsDisplayed()
        composeRule.waitUntil(10_000) {
            runCatching { composeRule.onNodeWithTag("entry-style.css").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-index.html").assertIsDisplayed()
        captureWorkspaceScreen("project")
        if (captureWorkspaceScreens) {
            composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed().performClick()
            composeRule.waitUntil(10_000) {
                runCatching {
                    composeRule.onNodeWithTag("workspace-tree-active-name").assertTextContains("Site")
                    composeRule.onNodeWithTag("workspace-tree-file-index.html").assertIsDisplayed()
                }.isSuccess
            }
            captureWorkspaceScreen("project-tree")
            composeRule.onNodeWithTag("workspace-tree-close").assertIsDisplayed().performClick()
            composeRule.waitUntil(10_000) {
                runCatching { composeRule.onNodeWithTag("entry-index.html").assertIsDisplayed() }.isSuccess
            }
        }
        composeRule.onNodeWithContentDescription("Filter this folder").performClick()
        composeRule.onNodeWithTag("folder-filter").performTextInput("index")
        composeRule.onAllNodesWithTag("entry-style.css").assertCountEquals(0)
        composeRule.onNodeWithTag("entry-index.html").performClick()
        composeRule.waitUntil(10_000) {
            runCatching { composeRule.onNodeWithTag("file-editor-input")
                .assertTextContains("Hello from AstraCode", substring = true) }.isSuccess
        }
        captureWorkspaceScreen("editor")
        val wideCaptureFailure = captureWideWorkspaceEditor()
        composeRule.onNodeWithTag("open-editor-drawer-button").performClick()
        composeRule.onNodeWithTag("drawer-Settings").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("File recovery").performScrollTo().performClick()
        composeRule.onNodeWithTag("workspace-refresh-trash").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-safety-close").performClick()
        composeRule.onNodeWithTag("file-editor-input").assertExists()
        if (captureWorkspaceScreens) {
            composeRule.onNodeWithTag("editor-back").performClick()
            composeRule.waitUntil(10_000) {
                runCatching { composeRule.onNodeWithTag("bottom-nav-build").assertIsDisplayed() }.isSuccess
            }
            composeRule.onNodeWithTag("bottom-nav-build").performClick()
            composeRule.waitUntil(10_000) {
                runCatching {
                    composeRule.onNodeWithTag("studio-BUILD").assertIsDisplayed()
                    composeRule.onNodeWithText("Debug APK").assertExists()
                }.isSuccess
            }
            captureWorkspaceScreen("build")
            composeRule.onNodeWithTag("studio-PREVIEW").assertIsDisplayed().assertIsEnabled().performClick()
            composeRule.waitUntil(10_000) {
                runCatching {
                    composeRule.onNodeWithTag("preview-path").assertIsDisplayed().assertTextContains("index.html")
                }.isSuccess
            }
            // The native WebView must actually render the page from the verified local
            // project, not just open the preview chrome or a blank/error placeholder.
            composeRule.waitUntil(10_000) {
                runCatching {
                    androidx.test.espresso.Espresso.onView(
                        androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(android.webkit.WebView::class.java)
                    ).check { view, missing ->
                        if (missing != null) throw missing
                        val webView = view as android.webkit.WebView
                        assertTrue(webView.isShown && webView.width > 0 && webView.height > 0 &&
                            webView.contentHeight > 0 && webView.progress == 100)
                        assertEquals("Site", webView.title)
                        assertTrue(webView.url.orEmpty().endsWith("/index.html"))
                    }
                }.isSuccess
            }
            // WebView progress is network/load state rather than a guarantee that
            // the next physical frame contains that page. Request Chromium visual
            // state, then require matching real window/screen pixels in its bounds.
            val pageReady = java.util.concurrent.CountDownLatch(1)
            val viewport = android.graphics.Rect()
            androidx.test.espresso.Espresso.onView(
                androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(android.webkit.WebView::class.java)
            ).check { view, missing ->
                if (missing != null) throw missing
                val webView = view as android.webkit.WebView
                val position = IntArray(2)
                webView.getLocationOnScreen(position)
                check(webView.getLocalVisibleRect(viewport)) { "The starter WebView is not visible" }
                viewport.offset(position[0], position[1])
                webView.postVisualStateCallback(1L, object : android.webkit.WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        webView.postInvalidateOnAnimation()
                        pageReady.countDown()
                    }
                })
                webView.postInvalidateOnAnimation()
            }
            check(pageReady.await(4, java.util.concurrent.TimeUnit.SECONDS)) {
                "The real starter WebView did not reach visual state"
            }
            captureWorkspaceScreen("preview", webViewport = viewport)
            composeRule.onNodeWithContentDescription("Back to workspace").assertIsDisplayed().performClick()
        }
        wideCaptureFailure?.let { throw IllegalStateException("Wide editor capture failed after restoring portrait", it) }
    }

    @Test
    fun buildAndExtensionToolsAreReachableWithoutRecoveryTabs() {
        composeRule.onAllNodesWithTag("bottom-nav-trash").assertCountEquals(0)
        composeRule.onAllNodesWithTag("bottom-nav-safety").assertCountEquals(0)
        composeRule.onNodeWithTag("bottom-nav-build").performClick()
        composeRule.onNodeWithText("Debug APK").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back to workspace").performClick()
        composeRule.onNodeWithTag("open-editor-drawer-button").performClick()
        composeRule.onNodeWithTag("menu-developer-tools").performScrollTo().performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithTag("drawer-Tools").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("drawer-Tools").performClick()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Extensions & skills").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Extensions & skills").performScrollTo().performClick()
        composeRule.onNodeWithTag("import-extension").assertIsDisplayed()
        composeRule.onNodeWithText("Kotlin essentials").assertIsDisplayed()
    }

    @Test
    fun emptyWorkspaceExplainsHowToCreateAFile() {
        composeRule.waitUntil(10_000){
            runCatching{composeRule.onNodeWithText("A clean workspace.").assertIsDisplayed()}.isSuccess
        }
        composeRule.onNodeWithText("A clean workspace.").assertIsDisplayed()
        composeRule.onNodeWithText("Create your first file").assertIsDisplayed()
        composeRule.onNodeWithText("0 ITEMS").assertIsDisplayed()
    }

    @Test
    fun folderRowsShowDirectChildCountsAndHiddenFilesCanBeEdited() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace.resolve("app/src"))
        Files.createDirectories(workspace.resolve("empty"))
        Files.write(workspace.resolve(".gitignore"), "build/\n".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("README.txt"), "Workspace fixture\n".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("app/build.gradle.kts"), "plugins {}\n".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("app/src/Main.kt"), "fun main() = Unit\n".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("app/src/.env"), "TOKEN=original".toByteArray(Charsets.UTF_8))

        recreateToFiles()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithText("4 ITEMS").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-.gitignore").assertTextContains("Hidden file", substring = true)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("entry-app").assertTextContains("2 items", substring = true)
                composeRule.onNodeWithTag("entry-empty").assertTextContains("0 items", substring = true)
            }.isSuccess
        }

        composeRule.onNodeWithTag("entry-app").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-src").assertTextContains("2 items", substring = true) }.isSuccess
        }
        composeRule.onNodeWithTag("entry-app").assertIsDisplayed()
        composeRule.onNodeWithTag("entry-src").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-.env").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-.env").assertTextContains("Hidden file · 14 B", substring = true)
        composeRule.onNodeWithTag("entry-.env").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("TOKEN=updated")
        composeRule.onNodeWithTag("save-file-button").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                workspace.resolve("app/src/.env").toFile().readText() == "TOKEN=updated"
            }.getOrDefault(false)
        }
        org.junit.Assert.assertEquals(
            "TOKEN=updated",
            workspace.resolve("app/src/.env").toFile().readText(),
        )
    }

    @Test
    fun editorDrawerOpensFullSettingsAndReturnsToUnsavedEditor(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_ai_preferences",android.content.Context.MODE_PRIVATE)
        val oldAuto=prefs.getBoolean("editor_auto_save",true)
        val fixture=File(context.filesDir,"workspace/SettingsDraft.txt")
        fixture.parentFile!!.mkdirs();fixture.writeText("original")
        prefs.edit().putBoolean("editor_auto_save",false).commit()
        try{
            recreateToFiles()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag("entry-SettingsDraft.txt").assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithTag("entry-SettingsDraft.txt").performClick()
            composeRule.waitUntil(10_000){runCatching{assertEquals("original",currentEditableEditorText())}.isSuccess}
            composeRule.onNodeWithTag("file-editor-input").performTextReplacement("unsaved settings draft")
            composeRule.onNodeWithTag("open-editor-drawer-button").performClick()
            composeRule.onNodeWithTag("drawer-Settings").performClick()
            composeRule.onNodeWithText("All settings").performScrollTo().performClick()
            composeRule.onNodeWithTag("settings-auto-save").assertTextContains("Auto Save").assertHasClickAction()
            val selector=composeRule.onNodeWithTag("settings-category-selector").assertTextContains("General").assertIsDisplayed()
            selector.performTouchInput{click(center)}
            composeRule.onNodeWithTag("settings-category-1").assertTextContains("AI & Models").assertIsDisplayed().assertHasClickAction()
                .performTouchInput{click(center)}
            composeRule.waitUntil(5_000){runCatching{
                selector.assertTextContains("AI & Models").assertIsDisplayed()
                composeRule.onNodeWithTag("settings-section-1").assertIsDisplayed()
            }.isSuccess}
            composeRule.onNodeWithTag("studio-window-back").performClick()
            composeRule.waitUntil(5_000){runCatching{assertEquals("unsaved settings draft",currentEditableEditorText())}.isSuccess}
            assertEquals("original",fixture.readText())
            composeRule.onNodeWithTag("save-file-button").performClick()
            composeRule.waitUntil(10_000){fixture.readText()=="unsaved settings draft"}
        }finally{prefs.edit().putBoolean("editor_auto_save",oldAuto).commit()}
    }

    // Read and edit the real workspace source buffer, then hide it without closing its tab.
    private fun exitFixtureBuffer(name:String,expected:String,replacement:String?=null){
        val file=composeRule.onNodeWithTag("entry-"+name)
        composeRule.waitUntil(10_000){runCatching{file.assertIsDisplayed()}.isSuccess}
        file.performClick()
        composeRule.waitUntil(10_000){runCatching{currentEditableEditorText()==expected}.getOrDefault(false)}
        if(replacement!=null){
            composeRule.onNodeWithTag("file-editor-input").performTextReplacement(replacement)
            assertEquals(replacement,currentEditableEditorText())
        }
        composeRule.onNodeWithTag("editor-back").performClick()
        composeRule.onNodeWithTag("workspace-files-screen").assertIsDisplayed()
    }

    private fun exitHardwareBack(){
        // Wait for actual Activity window focus and release any IME left by
        // the just-hidden editor. The key is dispatched to the Android window.
        composeRule.activityRule.scenario.onActivity{activity->
            val ime=activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ime?.hideSoftInputFromWindow(activity.window.decorView.windowToken,0)
        }
        composeRule.waitUntil(5_000){
            var focused=false
            composeRule.activityRule.scenario.onActivity{activity->
                val imeVisible=android.os.Build.VERSION.SDK_INT>=30&&activity.window.decorView.rootWindowInsets
                    ?.isVisible(android.view.WindowInsets.Type.ime())==true
                focused=activity.hasWindowFocus()&&!imeVisible
            }
            focused
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
    }

    private fun exitFromFilesToDecision(count:Int){
        // First Back is ordinary Files -> Home; second is the attempted exit
        // while the editor is hidden but its open buffers remain dirty.
        exitHardwareBack()
        composeRule.waitUntil(5_000){runCatching{
            composeRule.onNodeWithText("Welcome back",substring=true).assertIsDisplayed()
        }.isSuccess}
        exitHardwareBack()
        composeRule.onNodeWithTag("workspace-exit-drafts").assertIsDisplayed()
        composeRule.onNodeWithText(if(count==1)"One open file has unsaved changes." else "$count open files have unsaved changes.").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-exit-save").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithTag("workspace-exit-keep").assertIsDisplayed()
    }

    private fun assertExplicitExitFinished(timeoutMillis:Long=5_000){
        val scenario=composeRule.activityRule.scenario
        val deadline=android.os.SystemClock.uptimeMillis()+timeoutMillis
        while(scenario.state!=androidx.lifecycle.Lifecycle.State.DESTROYED&&android.os.SystemClock.uptimeMillis()<deadline){
            android.os.SystemClock.sleep(25)
        }
        assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED,scenario.state)
    }

    @Test
    fun rootBackPreservesAllHiddenDraftsAndFailedSaveDoesNotClose(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_ai_preferences",android.content.Context.MODE_PRIVATE)
        val previousAuto=prefs.getBoolean("editor_auto_save",true)
        val records=ProjectRecords(context,"private")
        val previousDrafts=records.read("drafts")
        val previousPending=records.read("pending")
        val root=File(context.filesDir,"workspace").apply{mkdirs()}
        val a=File(root,"ExitA.txt").apply{writeText("original A")}
        val b=File(root,"ExitB.txt").apply{writeText("original B")}
        try{
            prefs.edit().putBoolean("editor_auto_save",false).commit()
            records.save("drafts",emptyMap())
            records.save("pending",emptyMap())
            recreateToFiles()
            exitFixtureBuffer(a.name,"original A","draft A")
            exitFixtureBuffer(b.name,"original B","draft B")
            exitFromFilesToDecision(2)
            composeRule.onNodeWithTag("workspace-exit-keep").performClick()
            composeRule.onNodeWithTag("workspace-exit-drafts").assertDoesNotExist()
            composeRule.activityRule.scenario.onActivity{assertTrue(!it.isFinishing)}
            assertEquals("original A",a.readText())
            assertEquals("original B",b.readText())

            composeRule.onNodeWithTag("bottom-nav-files").performClick()
            exitFixtureBuffer(a.name,"draft A")
            exitFixtureBuffer(b.name,"draft B")
            // A legitimate external writer changed B after we loaded it.
            // A may save; the conditional save of B must keep its draft and disk bytes.
            b.writeText("newer disk B")
            exitFromFilesToDecision(2)
            composeRule.onNodeWithTag("workspace-exit-save").performClick()
            composeRule.waitUntil(15_000){runCatching{
                composeRule.onNodeWithTag("workspace-exit-problem").assertIsDisplayed()
            }.isSuccess}
            composeRule.onNodeWithTag("workspace-exit-problem").assertTextContains("ExitB.txt",substring=true)
            composeRule.onNodeWithTag("workspace-exit-drafts").assertIsDisplayed()
            composeRule.activityRule.scenario.onActivity{assertTrue(!it.isFinishing)}
            assertEquals("draft A",a.readText())
            assertEquals("newer disk B",b.readText())
            composeRule.onNodeWithTag("workspace-exit-keep").performClick()
            composeRule.onNodeWithTag("bottom-nav-files").performClick()
            exitFixtureBuffer(a.name,"draft A")
            exitFixtureBuffer(b.name,"draft B")

            exitFromFilesToDecision(1)
            val discard=composeRule.onNodeWithTag("workspace-exit-discard")
            if(!runCatching{discard.assertIsDisplayed()}.isSuccess)discard.performScrollTo()
            discard.assertTextContains("Close without saving").assertIsEnabled().performClick()
            assertExplicitExitFinished()
            assertEquals("draft A",a.readText())
            assertEquals("newer disk B",b.readText())
        }finally{
            prefs.edit().putBoolean("editor_auto_save",previousAuto).commit()
            records.save("drafts",previousDrafts)
            records.save("pending",previousPending)
        }
    }

    @Test
    fun rootBackSaveAllPersistsHiddenDraftsBeforeExplicitClose(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_ai_preferences",android.content.Context.MODE_PRIVATE)
        val previousAuto=prefs.getBoolean("editor_auto_save",true)
        val records=ProjectRecords(context,"private")
        val previousDrafts=records.read("drafts")
        val previousPending=records.read("pending")
        val root=File(context.filesDir,"workspace").apply{mkdirs()}
        val a=File(root,"ExitSavedA.txt").apply{writeText("first")}
        val b=File(root,"ExitSavedB.txt").apply{writeText("second")}
        try{
            prefs.edit().putBoolean("editor_auto_save",false).commit()
            records.save("drafts",emptyMap())
            records.save("pending",emptyMap())
            recreateToFiles()
            exitFixtureBuffer(a.name,"first","saved A")
            exitFixtureBuffer(b.name,"second","saved B")
            exitFromFilesToDecision(2)
            composeRule.onNodeWithTag("workspace-exit-save").performClick()
            assertExplicitExitFinished(15_000)
            assertEquals("saved A",a.readText())
            assertEquals("saved B",b.readText())
        }finally{
            prefs.edit().putBoolean("editor_auto_save",previousAuto).commit()
            records.save("drafts",previousDrafts)
            records.save("pending",previousPending)
        }
    }

    @Test
    fun mobileBackReturnsToPreviousBottomNavigationScreen() {
        // A previous unsaved editor session must not asynchronously steal the
        // Activity's focus when the user is navigating Files and Search.
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val fixture=File(context.filesDir,"workspace/BackNavigation.txt")
        fixture.parentFile!!.mkdirs();fixture.writeText("Back navigation fixture")
        val records=ProjectRecords(context,"private")
        val previousDrafts=records.read("drafts")
        val previousPending=records.read("pending")
        // Isolate an ordinary recovered draft, not an interrupted transaction.
        records.save("pending",emptyMap())
        records.save("drafts",previousDrafts+("BackNavigation.txt" to "unsaved recovery fixture"))
        try{
            recreateToFiles()
            composeRule.waitUntil(5_000){
                runCatching{
                    composeRule.onNodeWithTag("entry-BackNavigation.txt").assertIsDisplayed()
                    composeRule.onNodeWithTag("workspace-recovery-open").assertIsDisplayed()
                }.isSuccess
            }
            composeRule.onNodeWithTag("workspace-files-screen").assertIsDisplayed()
            composeRule.onNodeWithText("Recovered editor drafts").assertIsDisplayed()
            composeRule.onAllNodesWithContentDescription("Back to workspace").assertCountEquals(0)
            composeRule.onNodeWithTag("bottom-nav-search").performClick()
            composeRule.onNodeWithTag("workspace-search-screen").assertIsDisplayed()
            composeRule.onNodeWithText("Search & inspect").assertIsDisplayed()

            // Exercise Android's actual Back key. Require the real Activity
            // window to be focused and the IME hidden before injecting the key.
            try{
                composeRule.waitUntil(5_000){
                    var ready=false
                    composeRule.activityRule.scenario.onActivity{activity->
                        val imeVisible=android.os.Build.VERSION.SDK_INT>=30&&
                            activity.window.decorView.rootWindowInsets
                                ?.isVisible(android.view.WindowInsets.Type.ime())==true
                        ready=activity.hasWindowFocus()&&!imeVisible
                    }
                    ready
                }
            }catch(timeout:androidx.compose.ui.test.ComposeTimeoutException){
                val reviewOpen=runCatching{
                    composeRule.onAllNodesWithContentDescription("Back to workspace").fetchSemanticsNodes().isNotEmpty()
                }.getOrDefault(false)
                throw AssertionError("Search did not acquire the real window with keyboard hidden; recovery dialog open=$reviewOpen",timeout)
            }
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            try{
                composeRule.waitUntil(5_000){
                    composeRule.onAllNodesWithTag("workspace-files-screen").fetchSemanticsNodes().isNotEmpty()
                }
            }catch(timeout:androidx.compose.ui.test.ComposeTimeoutException){
                val stillSearch=runCatching{
                    composeRule.onAllNodesWithTag("workspace-search-screen").fetchSemanticsNodes().isNotEmpty()
                }.getOrDefault(false)
                throw AssertionError("Android Back did not return Files; Search still present=$stillSearch",timeout)
            }
            composeRule.onNodeWithTag("workspace-files-screen").assertIsDisplayed()
            assertTrue(composeRule.onNodeWithTag("bottom-nav-files")
                .fetchSemanticsNode().config[SemanticsProperties.Selected])
            composeRule.onNodeWithTag("entry-BackNavigation.txt").assertIsDisplayed()
            composeRule.onAllNodesWithTag("workspace-search-screen").assertCountEquals(0)
            composeRule.onAllNodesWithText("Search & inspect").assertCountEquals(0)
            composeRule.activityRule.scenario.onActivity { activity ->
                assertEquals(false, activity.isFinishing)
            }

            // The explicit recovery action is still available across screens and
            // opens the real reviewed draft panel without applying any edit.
            composeRule.onNodeWithTag("workspace-recovery-open").assertIsDisplayed().performClick()
            composeRule.onNodeWithText("Recover unsaved edits").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Review BackNavigation.txt").performScrollTo().assertIsDisplayed()
            assertEquals("unsaved recovery fixture",records.read("drafts")["BackNavigation.txt"])
            assertEquals("Back navigation fixture",fixture.readText())
            composeRule.onNodeWithContentDescription("Back to workspace").performClick()
            composeRule.onNodeWithTag("workspace-files-screen").assertIsDisplayed()
        }finally{
            records.save("drafts",previousDrafts)
            records.save("pending",previousPending)
        }
    }

    @Test
    fun contextMenuAndInspectorSupportRenameCopyMove() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace.resolve("folder"))
        Files.write(workspace.resolve("sample.txt"), "original".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("folder/child.txt"), "child".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithTag("entry-sample.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-sample.txt").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-context-rename").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-context-close").performClick()
        assertEquals(false, runCatching { composeRule.onNodeWithText("QUICK INSPECTOR").assertIsDisplayed() }.isSuccess)
        assertEquals(false, runCatching { composeRule.onNodeWithTag("workspace-entry-options-sample.txt").assertIsDisplayed() }.isSuccess)

        composeRule.onNodeWithContentDescription("Inspect sample.txt").performClick()
        composeRule.onNodeWithText("Sync").performScrollTo().performClick()
        composeRule.onNodeWithTag("sync-app-to-external").assertIsDisplayed()
        composeRule.onNodeWithTag("sync-external-to-app").assertIsDisplayed()
        composeRule.onNodeWithTag("sync-add-external-folder").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithContentDescription("Inspect sample.txt").performClick()
        composeRule.onNodeWithText("Rename").performScrollTo().performClick()
        composeRule.onNodeWithTag("workspace-operation-input").performTextReplacement("renamed.txt")
        composeRule.onNodeWithTag("confirm-workspace-operation").performClick()
        val renamed = workspace.resolve("renamed.txt")
        composeRule.waitUntil(timeoutMillis = 5_000) { Files.exists(renamed) && !Files.exists(workspace.resolve("sample.txt")) }

        composeRule.onNodeWithContentDescription("Inspect renamed.txt").performClick()
        composeRule.onNodeWithText("Copy").performScrollTo().performClick()
        composeRule.onNodeWithTag("workspace-operation-input").performTextReplacement("copy.txt")
        composeRule.onNodeWithTag("confirm-workspace-operation").performClick()
        val copied = workspace.resolve("copy.txt")
        composeRule.waitUntil(timeoutMillis = 5_000) { Files.exists(copied) }
        assertEquals("original", String(Files.readAllBytes(copied), Charsets.UTF_8))
        assertEquals("original", String(Files.readAllBytes(renamed), Charsets.UTF_8))

        composeRule.onNodeWithContentDescription("Inspect renamed.txt").performClick()
        composeRule.onNodeWithText("Move").performScrollTo().performClick()
        composeRule.onNodeWithTag("workspace-operation-input").performTextReplacement("folder/moved.txt")
        composeRule.onNodeWithTag("confirm-workspace-operation").performClick()
        val moved = workspace.resolve("folder/moved.txt")
        composeRule.waitUntil(timeoutMillis = 5_000) { Files.exists(moved) && !Files.exists(renamed) }
        assertEquals("original", String(Files.readAllBytes(moved), Charsets.UTF_8))
    }

    @Test
    fun inspectorShowsMetadataForFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.write(workspace.resolve("metadata-sample.txt"), "metadata".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-metadata-sample.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithContentDescription("Inspect metadata-sample.txt").performClick()
        composeRule.onNodeWithText("QUICK INSPECTOR").assertIsDisplayed()
        composeRule.onAllNodesWithTag("ai-floating-button").assertCountEquals(0)
        composeRule.onNodeWithText("Format").fetchSemanticsNode()
        composeRule.onNodeWithText("Created").fetchSemanticsNode()
        composeRule.onNodeWithText("Modified").fetchSemanticsNode()

        composeRule.onNodeWithText("Open item").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed() }.isSuccess
        }
        composeRule.onAllNodesWithTag("ai-floating-button").assertCountEquals(0)
    }

    @Test
    fun inspectorShowsMetadataForFolders() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace.resolve("metadata-folder"))
        Files.write(workspace.resolve("metadata-folder/child.txt"), "child".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-metadata-folder").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithContentDescription("Inspect metadata-folder").performClick()
        composeRule.onNodeWithText("QUICK INSPECTOR").assertIsDisplayed()
        composeRule.onNodeWithText("Format").fetchSemanticsNode()
        composeRule.onNodeWithText("Created").fetchSemanticsNode()
        composeRule.onNodeWithText("Modified").fetchSemanticsNode()
        composeRule.onNodeWithText("Direct children").fetchSemanticsNode()
    }

    @Test
    fun multiSelectCreatesAndExtractsZipWithoutChangingFileBytes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace.resolve("app/src"))
        val docxBytes = byteArrayOf(0, 1, -1, -128, 12, 42)
        Files.write(workspace.resolve("app/spec.docx"), docxBytes)
        Files.write(workspace.resolve("app/build.gradle.kts"), "plugins {}\\n".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("app/src/Main.kt"), "fun main() = Unit\\n".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-app").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithContentDescription("Enter app").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-build.gradle.kts").assertIsDisplayed() }.isSuccess
        }

        composeRule.onNodeWithTag("workspace-toggle-selection").performClick()
        composeRule.onNodeWithTag("workspace-select-spec.docx").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("workspace-selection-count").assertTextEquals("1 selected")
            }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-select-build.gradle.kts").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("workspace-selection-count").assertTextEquals("2 selected")
            }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-select-src").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("workspace-selection-count").assertTextEquals("3 selected")
            }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-bulk-zip").performClick()
        composeRule.onNodeWithTag("workspace-bulk-input").performTextReplacement("release.zip")
        composeRule.onNodeWithTag("confirm-workspace-bulk-action").performClick()

        // moveToZip intentionally publishes the archive before deleting sources.
        // Wait for the complete operation, not only the first observable side effect.
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Files.exists(workspace.resolve("app/release.zip")) &&
                !Files.exists(workspace.resolve("app/spec.docx")) &&
                !Files.exists(workspace.resolve("app/build.gradle.kts")) &&
                !Files.exists(workspace.resolve("app/src"))
        }
        assertEquals(false, Files.exists(workspace.resolve("app/spec.docx")))
        assertEquals(false, Files.exists(workspace.resolve("app/build.gradle.kts")))
        assertEquals(false, Files.exists(workspace.resolve("app/src")))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-release.zip").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-icon-release.zip", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("entry-release.zip").performClick()
        composeRule.onNodeWithTag("workspace-operation-input").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-extract-explanation")
            .assertTextContains("cannot be edited directly", substring = true)
        composeRule.onNodeWithTag("workspace-operation-input").performTextReplacement("app/restored")
        composeRule.onNodeWithTag("confirm-workspace-operation").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            Files.exists(workspace.resolve("app/restored/spec.docx")) &&
                Files.exists(workspace.resolve("app/restored/build.gradle.kts")) &&
                Files.exists(workspace.resolve("app/restored/src/Main.kt"))
        }
        assertArrayEquals(docxBytes, Files.readAllBytes(workspace.resolve("app/restored/spec.docx")))
        assertEquals(
            "plugins {}\\n",
            String(Files.readAllBytes(workspace.resolve("app/restored/build.gradle.kts")), Charsets.UTF_8),
        )
        assertEquals(
            "fun main() = Unit\\n",
            String(Files.readAllBytes(workspace.resolve("app/restored/src/Main.kt")), Charsets.UTF_8),
        )
        assertEquals(false, Files.exists(workspace.resolve("app/restored/app")))
    }

    @Test
    fun multiSelectCreatesZipAndExtractsBinaryAndSourceFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace.resolve("src"))
        val documentBytes = byteArrayOf(0, 1, 2, 127, -1, -128, 42)
        Files.write(workspace.resolve("Document.docx"), documentBytes)
        Files.write(workspace.resolve("src/Main.kt"), "fun main() = Unit\\n".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("entry-Document.docx").assertIsDisplayed()
                composeRule.onNodeWithTag("entry-src").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-toggle-selection").performClick()
        composeRule.onNodeWithTag("workspace-select-Document.docx").performClick()
        composeRule.onNodeWithTag("workspace-select-src").performClick()
        composeRule.onNodeWithTag("workspace-bulk-zip").performClick()
        composeRule.onNodeWithTag("workspace-bulk-input").performTextReplacement("bundle.zip")
        composeRule.onNodeWithTag("confirm-workspace-bulk-action").performClick()

        val archive = workspace.resolve("bundle.zip")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Files.isRegularFile(archive) &&
                !Files.exists(workspace.resolve("Document.docx")) &&
                !Files.exists(workspace.resolve("src")) &&
                runCatching {
                    composeRule.onNodeWithTag("workspace-toggle-selection").assertTextContains("Select")
                    composeRule.onNodeWithTag("entry-bundle.zip").assertIsDisplayed()
                }.isSuccess
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onAllNodesWithTag("workspace-bulk-input").assertCountEquals(0)
            }.isSuccess
        }
        composeRule.onNodeWithTag("entry-icon-bundle.zip", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("entry-bundle.zip").performClick()
        composeRule.onNodeWithTag("workspace-operation-input").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-extract-explanation")
            .assertTextContains("cannot be edited directly", substring = true)
        composeRule.onNodeWithTag("workspace-operation-input").performTextReplacement("restored")
        composeRule.onNodeWithTag("confirm-workspace-operation").performClick()

        val restoredDocument = workspace.resolve("restored/Document.docx")
        val restoredSource = workspace.resolve("restored/src/Main.kt")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Files.isRegularFile(restoredDocument) && Files.isRegularFile(restoredSource)
        }
        assertArrayEquals(documentBytes, Files.readAllBytes(restoredDocument))
        assertEquals(
            "fun main() = Unit\\n",
            String(Files.readAllBytes(restoredSource), Charsets.UTF_8),
        )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onAllNodesWithTag("workspace-operation-input").assertCountEquals(0)
            }.isSuccess
        }
    }

    
    @Test
    fun workspaceSafetyToolsSearchPreviewBatchRenameAndTrashUndoWork() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace.resolve("app/src"))
        Files.write(workspace.resolve("README.txt"), "Workspace fixture\n".toByteArray(Charsets.UTF_8))
        Files.write(workspace.resolve("app/src/Main.kt"), "fun main() = Unit\n".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithTag("workspace-safety-tools").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-safety-tools").performClick()
        composeRule.onNodeWithTag("workspace-safety-search-input").performTextReplacement("Main.kt")
        composeRule.onNodeWithTag("workspace-safety-search").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag("workspace-safety-results")
                    .assertTextContains("app/src/Main.kt", substring = true)
            }.isSuccess
        }

        composeRule.onNodeWithTag("workspace-preview-result-0").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("workspace-safety-preview-text")
                    .assertTextContains("fun main() = Unit", substring = true)
            }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-safety-preview-close").performScrollTo().performClick()

        composeRule.onNodeWithTag("workspace-batch-rename-input")
            .performScrollTo()
            .performTextReplacement("README.txt=README-renamed.txt")
        composeRule.onNodeWithTag("workspace-batch-rename").performScrollTo().performClick()
        composeRule.onNodeWithTag("workspace-batch-rename-confirm").assertIsDisplayed()
        assertEquals(false, Files.exists(workspace.resolve("README-renamed.txt")))
        composeRule.onNodeWithTag("workspace-batch-rename-confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Files.exists(workspace.resolve("README-renamed.txt")) &&
                !Files.exists(workspace.resolve("README.txt"))
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag("workspace-safety-close").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-safety-close").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("entry-README-renamed.txt").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.onNodeWithContentDescription("Inspect README-renamed.txt").performClick()
        composeRule.onNodeWithText("Move to Trash").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirm-workspace-delete").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            !Files.exists(workspace.resolve("README-renamed.txt"))
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithText("Undo").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Files.exists(workspace.resolve("README-renamed.txt")) &&
                workspace.resolve("README-renamed.txt").toFile().readText() == "Workspace fixture\n"
        }
    }


    @Test
    fun editorCanCollapseAndExpandCodeWithoutChangingSavedText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val sample = workspace.resolve("FoldSample.kt")
        val source = "fun main() {\n    println(\"first\")\n    println(\"second\")\n}\n"
        Files.write(sample, source.toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithTag("entry-FoldSample.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-FoldSample.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("fun main()", substring = true)
            }.isSuccess
        }

        composeRule.onNodeWithTag("editor-tools-open").performClick()
        composeRule.onNodeWithTag("editor-tools-group-editor").performClick()
        val foldButton = composeRule.onNodeWithTag("editor-fold-toggle-1")
        foldButton.assertIsDisplayed()
        foldButton.performClick()
        foldButton.assertTextContains("▸", substring = true)
        assertEquals(source, String(Files.readAllBytes(sample), Charsets.UTF_8))

        foldButton.performClick()
        foldButton.assertTextContains("▾", substring = true)
        assertEquals(source, String(Files.readAllBytes(sample), Charsets.UTF_8))
    }

    @Test
    fun editorCanInsertEmojiAndSymbolsToggleWordWrapAndAutosave() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val sample = workspace.resolve("UnicodeEditor.txt")
        Files.write(sample, "start".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithTag("entry-UnicodeEditor.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-UnicodeEditor.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("start", substring = true)
            }.isSuccess
        }

        composeRule.onNodeWithTag("file-editor-input").performTextReplacement("hello ")
        composeRule.onNodeWithTag("file-editor-input").performTextInput("😀")
        composeRule.onNodeWithTag("file-editor-input").assertTextContains("hello 😀", substring = true)

        composeRule.onNodeWithTag("editor-tools-open").performClick()
        composeRule.onNodeWithTag("editor-tools-group-editor").performClick()
        composeRule.onNodeWithTag("editor-word-wrap-toggle").assertTextContains("Word wrap: On")
        composeRule.onNodeWithTag("editor-word-wrap-toggle").performClick()
        composeRule.onNodeWithTag("editor-word-wrap-toggle").assertTextContains("Word wrap: Off")
        composeRule.onNodeWithTag("editor-word-wrap-toggle").performClick()
        composeRule.onNodeWithTag("editor-word-wrap-toggle").assertTextContains("Word wrap: On")

        composeRule.waitUntil(timeoutMillis = 10_000) {
            String(Files.readAllBytes(sample), Charsets.UTF_8) == "hello 😀"
        }
        assertEquals("hello 😀", String(Files.readAllBytes(sample), Charsets.UTF_8))
    }

    @Test
    fun editorCanFindReplaceAndKeepsLineNumbersOutOfSavedText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace)
        val sample = workspace.resolve("SearchReplace.kt")
        val original="val target = 1\nval target = 2\n// aaaaa\n"
        Files.write(sample, original.toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { composeRule.onNodeWithTag("entry-SearchReplace.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-SearchReplace.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("val target = 1", substring = true)
            }.isSuccess
        }

        composeRule.onNodeWithTag("editor-tools-open").performClick()
        composeRule.onNodeWithTag("editor-tools-group-editor").performClick()
        composeRule.onNodeWithTag("editor-find-toggle").performClick()
        // Navigation must cycle through exactly the two counted, non-overlapping
        // literal matches rather than selecting a third overlapping suffix.
        composeRule.onNodeWithTag("editor-find-input").performTextReplacement("aa")
        composeRule.onNodeWithTag("editor-find-count").assertTextContains("2 matches")
        val editor=composeRule.onNodeWithTag("file-editor-input")
        val overlapStart=original.lastIndexOf("aaaaa")
        editor.performSemanticsAction(SemanticsActions.SetSelection){it(0,0,true)}
        composeRule.onNodeWithTag("editor-find-previous").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000){runCatching{
            assertEquals(androidx.compose.ui.text.TextRange(overlapStart+2,overlapStart+4),
                editor.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }.isSuccess}
        composeRule.onNodeWithTag("editor-find-next").performClick()
        composeRule.waitUntil(5_000){runCatching{
            assertEquals(androidx.compose.ui.text.TextRange(overlapStart,overlapStart+2),
                editor.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }.isSuccess}
        composeRule.onNodeWithTag("editor-find-input").performTextReplacement("target")
        composeRule.onNodeWithTag("editor-replace-input").performTextReplacement("answer")
        composeRule.onNodeWithTag("editor-find-next").performClick()
        composeRule.onNodeWithTag("editor-replace-one").performClick()
        composeRule.onNodeWithTag("file-editor-input").assertTextContains("val answer = 1", substring = true)
        composeRule.onNodeWithTag("file-editor-input").assertTextContains("val target = 2", substring = true)

        composeRule.onNodeWithTag("editor-replace-input").performTextReplacement("item")
        composeRule.onNodeWithTag("editor-replace-all").performClick()
        composeRule.onNodeWithTag("file-editor-input").assertTextContains("val item = 2", substring = true)
        composeRule.onNodeWithTag("file-editor-input").assertTextContains("val answer = 1", substring = true)

        // Search/replace owns its close control; reopening the floating tools is unnecessary.
        composeRule.onNodeWithTag("editor-find-close").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("editor-find-panel").assertDoesNotExist()
        composeRule.onNodeWithTag("file-editor-input").assertTextContains("val item = 2", substring = true)
        composeRule.onNodeWithTag("file-editor-input").assertTextContains("val answer = 1", substring = true)
        composeRule.onNodeWithTag("save-file-button").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            String(Files.readAllBytes(sample), Charsets.UTF_8) == "val answer = 1\nval item = 2\n// aaaaa\n"
        }
        assertEquals("val answer = 1\nval item = 2\n// aaaaa\n", String(Files.readAllBytes(sample), Charsets.UTF_8))
    }


    @Test
    fun plusMenuAndFolderLongPressCanCreateNestedFilesAndFolders() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")

        composeRule.onNodeWithTag("workspace-create-menu-button").performClick()
        composeRule.onNodeWithTag("new-folder-button").performClick()
        composeRule.onNodeWithTag("new-folder-name-input").performTextInput("parent")
        composeRule.onNodeWithTag("confirm-create-folder").performClick()
        val parent = workspace.resolve("parent")
        composeRule.waitUntil(timeoutMillis = 5_000) { Files.isDirectory(parent) }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-parent").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-parent").assertIsDisplayed()

        composeRule.onNodeWithTag("entry-parent").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-context-new-folder").performClick()
        composeRule.onNodeWithTag("new-folder-name-input").performTextInput("child")
        composeRule.onNodeWithTag("confirm-create-folder").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { Files.isDirectory(parent.resolve("child")) }

        composeRule.onNodeWithTag("entry-parent").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-context-new-file").performClick()
        composeRule.onNodeWithTag("new-file-name-input").performTextInput("Inside.kt")
        composeRule.onNodeWithTag("confirm-create-file").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) { Files.isRegularFile(parent.resolve("Inside.kt")) }
        assertTrue(Files.isDirectory(parent.resolve("child")))
        assertTrue(Files.isRegularFile(parent.resolve("Inside.kt")))
    }

    @Test
    fun changePathMovesToTappedFolderAndCreateNewFolderMovesAutomatically() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")

        composeRule.onNodeWithTag("workspace-create-menu-button").performClick()
        composeRule.onNodeWithTag("new-folder-button").performClick()
        composeRule.onNodeWithTag("new-folder-name-input").performTextInput("existing")
        composeRule.onNodeWithTag("confirm-create-folder").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { Files.isDirectory(workspace.resolve("existing")) }

        composeRule.onNodeWithTag("workspace-create-menu-button").performClick()
        composeRule.onNodeWithTag("new-file-button").performClick()
        composeRule.onNodeWithTag("new-file-name-input").performTextInput("Moved.txt")
        composeRule.onNodeWithTag("confirm-create-file").performClick()
        val original = workspace.resolve("Moved.txt")
        composeRule.waitUntil(timeoutMillis = 10_000) { Files.isRegularFile(original) }
        composeRule.onNodeWithTag("editor-back").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-Moved.txt").assertIsDisplayed() }.isSuccess
        }

        composeRule.onNodeWithTag("entry-Moved.txt").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-context-rename").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-context-delete").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-context-change-path").performClick()
        composeRule.onNodeWithTag("change-path-destination-existing").performClick()
        val moved = workspace.resolve("existing/Moved.txt")
        composeRule.waitUntil(timeoutMillis = 10_000) { Files.isRegularFile(moved) && !Files.exists(original) }
        assertEquals(false, Files.exists(original))

        // The disk operation completes before the main-thread success path
        // dismisses the modal and publishes the new directory listing.
        // A real user cannot tap the covered explorer while the move dialog
        // is still open. Wait for the accessible, current folder row instead
        // of treating the filesystem move itself as a UI completion receipt.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("change-path-close").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("entry-name-Moved.txt", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty() &&
                runCatching {
                    composeRule.onNodeWithTag("entry-existing").assertIsDisplayed().assertHasClickAction()
                }.isSuccess
        }
        composeRule.onNodeWithTag("entry-existing").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("entry-name-existing/Moved.txt", useUnmergedTree = true)
                    .assertIsDisplayed().assertTextEquals("Moved.txt")
                composeRule.onNodeWithTag("entry-Moved.txt").assertIsDisplayed().assertHasClickAction()
            }.isSuccess
        }
        composeRule.onNodeWithTag("entry-Moved.txt").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-context-change-path").performClick()
        composeRule.onNodeWithTag("change-path-new-folder").performClick()
        composeRule.onNodeWithTag("change-path-new-folder-name").performTextInput("created-destination")
        composeRule.onNodeWithTag("change-path-create-folder-and-move").performClick()
        val movedAgain = workspace.resolve("existing/created-destination/Moved.txt")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Files.isRegularFile(movedAgain) && !Files.exists(moved)
        }
        assertTrue(Files.isDirectory(workspace.resolve("existing/created-destination")))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("change-path-create-folder-and-move").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("change-path-close").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithTag("entry-name-existing/Moved.txt", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty() &&
                runCatching {
                    composeRule.onNodeWithTag("entry-name-existing/created-destination", useUnmergedTree = true)
                        .assertIsDisplayed().assertTextEquals("created-destination")
                    composeRule.onNodeWithTag("entry-created-destination").assertIsDisplayed().assertHasClickAction()
                }.isSuccess
        }
    }


    @Test
    fun creationRejectsReservedNamesIgnoringCase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")

        composeRule.onNodeWithTag("workspace-create-menu-button").performClick()
        composeRule.onNodeWithTag("new-folder-button").performClick()
        composeRule.onNodeWithTag("new-folder-name-input").performTextInput(".ASTRACODE-trash")
        composeRule.onNodeWithTag("confirm-create-folder").performClick()

        assertEquals(false, Files.exists(workspace.resolve(".ASTRACODE-trash")))
        composeRule.onNodeWithTag("new-folder-name-input").assertIsDisplayed()
    }

    @Test
    fun renameSavesDirtyDraftBeforeChangingPath() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        val original = workspace.resolve("README.txt")
        val renamed = workspace.resolve("README-renamed.txt")
        val draft = "Draft must survive a rename"
        Files.write(original, "Original text".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-README.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-README.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input").assertTextContains("Original text", substring = true)
            }.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement(draft)
        composeRule.onNodeWithTag("editor-back").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-README.txt").assertIsDisplayed() }.isSuccess
        }

        // Request rename immediately while the draft is dirty. A simulated long press
        // takes longer than the autosave delay. Exercise the physical gesture after the move.
        composeRule.onNodeWithTag("entry-README.txt").performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.onNodeWithTag("workspace-context-rename").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("workspace-operation-input").performTextReplacement("README-renamed.txt")
        composeRule.onNodeWithTag("confirm-workspace-operation").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            Files.isRegularFile(renamed) &&
                String(Files.readAllBytes(renamed), Charsets.UTF_8) == draft &&
                !Files.exists(original)
        }
        // Give the autosave debounce a chance to expose any stale-path write.
        Thread.sleep(700)
        assertEquals(draft, String(Files.readAllBytes(renamed), Charsets.UTF_8))
        assertEquals(false, Files.exists(original))
        composeRule.onNodeWithTag("entry-README-renamed.txt").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-context-rename").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-context-close").performClick()
        composeRule.onNodeWithTag("entry-README-renamed.txt").performClick()
        composeRule.waitUntil(5_000) {
            runCatching { currentEditableEditorText() == draft }.getOrDefault(false)
        }
    }

    @Test
    fun bulkDeletePreservesDirtyEditorContentsInTrash() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        val original = workspace.resolve("README.txt")
        val draft = "Unsaved content that must remain recoverable"
        Files.write(original, "Original text".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-README.txt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-README.txt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("file-editor-input").performTextReplacement(draft)
        composeRule.onNodeWithTag("editor-back").performClick()

        composeRule.onNodeWithTag("workspace-toggle-selection").performClick()
        composeRule.onNodeWithTag("workspace-select-README.txt").performClick()
        composeRule.onNodeWithTag("workspace-bulk-delete").performClick()
        composeRule.onNodeWithTag("confirm-workspace-bulk-action").performClick()

        val trash = workspace.resolve(".astracode-trash/items")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            !Files.exists(original) && Files.isDirectory(trash) &&
                Files.walk(trash).use { paths ->
                    paths.filter { it.fileName.toString() == "payload" && Files.isRegularFile(it) }
                        .anyMatch { String(Files.readAllBytes(it), Charsets.UTF_8) == draft }
                }
        }
        assertEquals(false, Files.exists(original))
    }


    @Test
    fun floatingEditorToolsCanMoveAndApplyBasicActions() {
        val workspaceRoot = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "workspace")
        workspaceRoot.mkdirs()
        val sample = File(workspaceRoot, "FloatingTools.kt")
        sample.writeText("val answer = 42")
        recreateToFiles()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-file-list").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-file-list")
            .performScrollToNode(hasTestTag("entry-FloatingTools.kt"))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-FloatingTools.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-FloatingTools.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed() }.isSuccess
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("editor-tools-drag-handle").assertIsDisplayed() }.isSuccess
        }

        composeRule.onNodeWithTag("editor-tools-drag-handle").performTouchInput {
            down(center)
            moveBy(Offset(-120f, -120f))
            up()
        }
        composeRule.onNodeWithTag("editor-tools-open").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("editor-tools-group-basic").assertIsDisplayed()
        composeRule.onNodeWithTag("editor-tool-duplicate_line").performClick()
        composeRule.onNodeWithTag("save-file-button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            sample.isFile && sample.readText() == "val answer = 42\nval answer = 42"
        }
        assertEquals("val answer = 42\nval answer = 42", sample.readText())
    }

    @Test
    fun floatingEditorToolsApplyAstraCodeContextCapsule() {
        val workspaceRoot = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "workspace")
        workspaceRoot.mkdirs()
        val sample = File(workspaceRoot, "ContextCapsule.kt")
        sample.writeText("fun main() = 42")
        recreateToFiles()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-file-list").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-file-list")
            .performScrollToNode(hasTestTag("entry-ContextCapsule.kt"))
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-ContextCapsule.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-ContextCapsule.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("editor-tools-open").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("editor-tools-group-astracode").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("editor-tools-group-astracode").performClick()
        composeRule.onNodeWithTag("editor-tool-context_capsule").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("editor-find-message")
                    .assertTextContains("Copied AstraCode Context Capsule to clipboard.")
            }.isSuccess
        }
        composeRule.onNodeWithTag("editor-find-message").assertTextContains("Copied AstraCode Context Capsule to clipboard.")
    }


    @Test
    fun floatingEditorToolsDescribeKotlinSymbolsOffline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspaceRoot = File(context.filesDir, "workspace")
        workspaceRoot.mkdirs()
        val sample = File(workspaceRoot, "SymbolReference.kt")
        sample.writeText("")
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-SymbolReference.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-SymbolReference.kt").performClick()
        val editor = composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { editor.assertIsDisplayed() }.isSuccess
        }
        editor.performTextInput("println")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                assertTrue(editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text.contains("println"))
            }.isSuccess
        }

        composeRule.onNodeWithTag("editor-tools-open").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("editor-tools-group-astracode").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("editor-tools-group-astracode").performClick()
        composeRule.onNodeWithTag("editor-tool-describe_symbol").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("language-reference-dialog").assertIsDisplayed() }.isSuccess
        }

        val categoryText = composeRule.onNodeWithTag("language-reference-category", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }
        val descriptionText = composeRule.onNodeWithTag("language-reference-description", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }
        val expectedReference = describeLanguageSymbolAt("println", "SymbolReference.kt", 7)
        composeRule.onNodeWithTag("language-reference-symbol", useUnmergedTree = true).assertTextContains("println")
        assertTrue(
            "Symbol reference category mismatch: actual=[$categoryText], expected helper=[$expectedReference], description=[$descriptionText]",
            categoryText.contains("Built-in function"),
        )
        assertTrue(
            "Symbol reference description mismatch: actual=[$descriptionText], expected helper=[$expectedReference]",
            descriptionText.contains("standard output"),
        )
        composeRule.onNodeWithTag("language-reference-close").performClick()
    }



    @Test
    fun missingManagedProjectStaysUnavailableAndOnlyConfirmedBookmarkIsRemoved() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_workspace",android.content.Context.MODE_PRIVATE)
        val id="managed-"+java.util.UUID.randomUUID().toString()
        val absent=File(context.filesDir,"named-workspaces/$id")
        val privateFile=File(context.filesDir,"workspace/Keep.kt")
        privateFile.parentFile?.mkdirs()
        privateFile.writeText("class Keep")
        assertTrue(!absent.exists())
        prefs.edit()
            .putString("named_workspaces",org.json.JSONArray().put(
                org.json.JSONObject().put("id",id).put("name","Unavailable project")).toString())
            .putString("active_workspace_id",id).commit()
        composeRule.activityRule.scenario.recreate()
        composeRule.waitUntil(10_000) {
            prefs.getString("active_workspace_id","")=="private" &&
                runCatching{composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed()}.isSuccess
        }
        assertTrue(!absent.exists())
        assertEquals("class Keep",privateFile.readText())
        assertEquals(id,org.json.JSONArray(prefs.getString("named_workspaces","[]")).getJSONObject(0).getString("id"))

        val tag="workspace-tree-workspace-$id"
        composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed().performClick()
        composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag(tag).assertIsDisplayed()}.isSuccess}
        composeRule.onNodeWithTag(tag).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText("Could not open workspace Unavailable project",substring=true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("private",prefs.getString("active_workspace_id",""))
        assertTrue(!absent.exists())
        assertEquals("class Keep",privateFile.readText())

        // The unavailable bookmark remains visible and can be explicitly
        // removed, without creating an empty substitute or deleting anything.
        composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag(tag).assertIsDisplayed()}.isSuccess}
        composeRule.onNodeWithTag(tag).performTouchInput{longClick()}
        composeRule.onNodeWithTag("workspace-tree-workspace-delete").performClick()
        composeRule.onNodeWithTag("workspace-tree-workspace-delete-confirm").performClick()
        composeRule.waitUntil(10_000){
            org.json.JSONArray(prefs.getString("named_workspaces","[]")).length()==0
        }
        assertEquals("private",prefs.getString("active_workspace_id",""))
        assertTrue(!absent.exists())
        assertEquals("class Keep",privateFile.readText())
    }

    @Test
    fun redirectedManagedBookmarkCannotOpenOrDeleteSiblingProject() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=context.getSharedPreferences("astracode_workspace",android.content.Context.MODE_PRIVATE)
        val actualId="managed-"+java.util.UUID.randomUUID().toString()
        val aliasId="managed-"+java.util.UUID.randomUUID().toString()
        val parent=File(context.filesDir,"named-workspaces").also{it.mkdirs()}
        val original=File(parent,actualId).also{it.mkdir()}
        val alias=File(parent,aliasId)
        val source=File(original,"Original.kt").also{it.writeText("original bytes")}
        try {
            Files.createSymbolicLink(alias.toPath(),original.toPath())
            val saved=org.json.JSONArray()
                .put(org.json.JSONObject().put("id",actualId).put("name","Original project"))
                .put(org.json.JSONObject().put("id",aliasId).put("name","Redirected project"))
            prefs.edit().putString("named_workspaces",saved.toString()).putString("active_workspace_id","private").commit()
            composeRule.activityRule.scenario.recreate()
            composeRule.waitUntil(10_000) {
                runCatching{composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed()}.isSuccess
            }
            val tag="workspace-tree-workspace-$aliasId"
            composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag(tag).assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithTag(tag).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(10_000){
                composeRule.onAllNodesWithText("Could not open workspace Redirected project",substring=true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals("private",prefs.getString("active_workspace_id",""))
            assertEquals("original bytes",source.readText())
            composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag(tag).assertIsDisplayed()}.isSuccess}
            composeRule.onNodeWithTag(tag).performTouchInput{longClick()}
            composeRule.onNodeWithTag("workspace-tree-workspace-delete").performClick()
            composeRule.onNodeWithTag("workspace-tree-workspace-delete-confirm").performClick()
            composeRule.waitUntil(10_000){
                composeRule.onAllNodesWithText("Refused to delete workspace Redirected project",substring=true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(Files.isSymbolicLink(alias.toPath()))
            assertEquals("original bytes",source.readText())
            assertEquals(2,org.json.JSONArray(prefs.getString("named_workspaces","[]")).length())
            assertEquals("private",prefs.getString("active_workspace_id",""))
        } finally {
            Files.deleteIfExists(alias.toPath())
            original.deleteRecursively()
        }
    }

    @Test
    fun hamburgerTreeCreatesRenamesAndDeletesNamedWorkspaces() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val namedRoot = File(context.filesDir, "named-workspaces")
        namedRoot.deleteRecursively()
        context.getSharedPreferences("astracode_workspace", android.content.Context.MODE_PRIVATE)
            .edit().remove("named_workspaces").remove("active_workspace_id").apply()
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
        composeRule.onNodeWithTag("workspace-tree-create-workspace").performClick()
        composeRule.onNodeWithTag("workspace-create-name").performTextInput("Sandbox")
        composeRule.onNodeWithTag("workspace-create-confirm").performClick()

        val preferences = context.getSharedPreferences("astracode_workspace", android.content.Context.MODE_PRIVATE)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { org.json.JSONArray(preferences.getString("named_workspaces", "[]")).length() == 1 }
                .getOrDefault(false)
        }
        val createdId = org.json.JSONArray(preferences.getString("named_workspaces", "[]"))
            .getJSONObject(0).getString("id")
        val createdRoot = File(namedRoot, createdId)
        assertTrue("A named workspace should have a real private folder", createdRoot.isDirectory)

        val sourceFile = File(createdRoot, "Main.kt")
        sourceFile.writeText("fun main() = Unit\n")
        assertTrue("The new workspace should have its own source file", sourceFile.isFile)

        composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
        val workspaceTag = "workspace-tree-workspace-$createdId"
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag(workspaceTag).assertIsDisplayed() }.isSuccess
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("workspace-tree-file-Main.kt").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.onNodeWithTag(workspaceTag).performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-tree-workspace-rename").performClick()
        composeRule.onNodeWithTag("workspace-rename-name").performTextReplacement("Renamed")
        composeRule.onNodeWithTag("workspace-rename-confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag(workspaceTag).assertTextContains("Renamed") }.isSuccess
        }

        composeRule.onNodeWithTag(workspaceTag).performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-tree-workspace-delete").performClick()
        composeRule.onNodeWithTag("workspace-tree-workspace-delete-confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            !createdRoot.exists() &&
                runCatching { composeRule.onAllNodesWithTag(workspaceTag).assertCountEquals(0) }.isSuccess
        }
        assertTrue("The deleted named workspace should be removed from storage", !createdRoot.exists())
    }

    @Test
    fun longPressingWorkspaceRootCanCreateFolder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = File(context.filesDir, "workspace")
        workspace.deleteRecursively()
        workspace.mkdirs()
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
        composeRule.onNodeWithTag("workspace-tree-root").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-tree-context-new-folder").performClick()
        composeRule.onNodeWithTag("new-folder-name-input").performTextInput("src")
        composeRule.onNodeWithTag("confirm-create-folder").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { File(workspace, "src").isDirectory }
        assertTrue(File(workspace, "src").isDirectory)
    }

    @Test
    fun privateWorkspaceCanBeRenamedAndCleared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = File(context.filesDir, "workspace")
        workspace.deleteRecursively()
        workspace.mkdirs()
        val existing = File(workspace, "Existing.kt")
        existing.writeText("fun main() = Unit\n")

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("open-workspace-tree-button").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
        val privateTag = "workspace-tree-workspace-private"
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag(privateTag).assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag(privateTag).performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-tree-workspace-rename").performClick()
        composeRule.onNodeWithTag("workspace-rename-name").performTextReplacement("Starter Project")
        composeRule.onNodeWithTag("workspace-rename-confirm").performClick()

        val preferences = context.getSharedPreferences(
            "astracode_workspace",
            android.content.Context.MODE_PRIVATE,
        )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            preferences.getString("workspace_name_overrides", null)
                ?.contains("Starter Project") == true
        }
        composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag(privateTag).assertTextContains("Starter Project") }.isSuccess
        }
        composeRule.onNodeWithTag(privateTag).performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-tree-workspace-delete").performClick()
        composeRule.onNodeWithTag("workspace-tree-workspace-delete-confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { !existing.exists() && workspace.isDirectory }
        assertTrue("Deleting the private workspace should clear its files", !existing.exists())
        assertTrue("The private workspace should remain available as an empty fallback", workspace.isDirectory)
    }
    @Test
    fun hamburgerWorkspaceTreeExpandsFoldersCollapsesAndOpensNestedFile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = context.filesDir.toPath().resolve("workspace")
        Files.createDirectories(workspace.resolve("app/src"))
        val sample = workspace.resolve("app/src/Main.kt")
        Files.write(sample, "fun main() = Unit\n".toByteArray(Charsets.UTF_8))
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-file-list").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("open-workspace-tree-button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-tree-root").assertIsDisplayed() }.isSuccess
        }

        composeRule.onNodeWithTag("workspace-tree-root").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-tree-context-new-file").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-tree-context-new-folder").assertIsDisplayed()
        listOf(
            "workspace-tree-context-rename",
            "workspace-tree-context-delete",
            "workspace-tree-context-change-path",
        ).forEach { tag ->
            composeRule.onAllNodesWithTag(tag).assertCountEquals(0)
        }
        composeRule.onNodeWithTag("workspace-tree-context-cancel").performClick()
        composeRule.onAllNodesWithTag("workspace-tree-context-new-file").assertCountEquals(0)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-tree-folder-app").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-tree-folder-app").performTouchInput { longClick() }
        composeRule.onNodeWithTag("workspace-tree-context-new-file").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-tree-context-rename").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-tree-context-delete").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-tree-context-change-path").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-tree-context-cancel").performClick()
        composeRule.onAllNodesWithTag("workspace-tree-context-new-file").assertCountEquals(0)

        composeRule.onNodeWithTag("workspace-tree-expand-root").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-tree-folder-app").assertIsDisplayed() }.isFailure
        }
        composeRule.onNodeWithTag("workspace-tree-expand-root").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-tree-folder-app").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-tree-expand-app").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-tree-folder-app-src").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-tree-expand-app-src").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("workspace-tree-file-app-src-Main.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("workspace-tree-file-app-src-Main.kt").performTouchInput { longClick() }
        composeRule.onAllNodesWithTag("workspace-tree-context-new-file").assertCountEquals(0)
        composeRule.onNodeWithTag("workspace-tree-context-rename").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-tree-context-delete").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-tree-context-change-path").assertIsDisplayed()
        composeRule.onNodeWithTag("workspace-tree-context-cancel").performClick()
        composeRule.onAllNodesWithTag("workspace-tree-context-rename").assertCountEquals(0)

        composeRule.onNodeWithTag("workspace-tree-file-app-src-Main.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching {
                composeRule.onNodeWithTag("file-editor-input")
                    .assertTextContains("fun main() = Unit", substring = true)
            }.isSuccess
        }
        assertEquals("fun main() = Unit\n", String(Files.readAllBytes(sample), Charsets.UTF_8))
    }
    @Test
    fun localLanguageServerProfileCanBeConfiguredFromEditorDrawer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workspace = File(context.filesDir, "workspace")
        workspace.mkdirs()
        val sample = File(workspace, "Main.kt")
        sample.writeText("fun main() = Unit\n")
        recreateToFiles()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("entry-Main.kt").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithTag("entry-Main.kt").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithTag("file-editor-input").assertIsDisplayed() }.isSuccess
        }

        composeRule.onNodeWithTag("open-editor-drawer-button").performClick()
        composeRule.onNodeWithTag("editor-hamburger-drawer").assertIsDisplayed()
        composeRule.onNodeWithText("LSP").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithText("LANGUAGE SERVICES", substring = true).assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithText("LANGUAGE SERVICES", substring = true).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onAllNodesWithText("Configure").assertCountEquals(1) }.isSuccess
        }
        composeRule.onNodeWithText("Configure").performScrollTo()
        composeRule.onNodeWithText("Configure").assertIsDisplayed()
        composeRule.onNodeWithText("Configure").performClick()
        composeRule.onNodeWithTag("lsp-command-args").performTextInput("[\"/system/bin/sh\",\"-c\",\"exit 0\"]")
        composeRule.onNodeWithTag("lsp-config-save").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithText("Configured").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithText("Configured").assertIsDisplayed()
        assertTrue(sample.isFile)
    }

    @Test
    fun editorHamburgerDrawerUsesLiveBuffersAndKeepsWorkspaceExplorerAvailable() {
        composeRule.onNodeWithTag("workspace-create-menu-button").performClick()
        composeRule.onNodeWithTag("new-file-button").performClick()
        composeRule.onNodeWithTag("new-file-name-input").performTextInput("Drawer.kt")
        composeRule.onNodeWithTag("confirm-create-file").performClick()

        val editor = composeRule.onNodeWithTag("file-editor-input")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            runCatching { editor.assertIsDisplayed() }.isSuccess
        }
        editor.assertIsDisplayed()

        composeRule.onNodeWithTag("open-editor-drawer-button").performClick()
        composeRule.onNodeWithTag("editor-hamburger-drawer").assertIsDisplayed()
        composeRule.onNodeWithTag("drawer-buffer-Drawer.kt").assertIsDisplayed()
        composeRule.onNodeWithTag("drawer-workspace-private").assertIsDisplayed()

        composeRule.onNodeWithText("Files").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching { composeRule.onNodeWithText("Open Explorer").assertIsDisplayed() }.isSuccess
        }
        composeRule.onNodeWithText("Open Explorer").performScrollTo()
        composeRule.onNodeWithText("Open Explorer").performClick()
        composeRule.onNodeWithTag("workspace-tree-list").assertIsDisplayed()
    }


    @Test
    fun chatRemainsReachableWithoutFloatingMascot() {
        composeRule.onAllNodesWithTag("ai-floating-button").assertCountEquals(0)
        composeRule.onNodeWithContentDescription("Open editor drawer").performClick()
        composeRule.onAllNodesWithTag("ai-floating-button").assertCountEquals(0)
        composeRule.onNodeWithContentDescription("Close drawer").performClick()
        composeRule.onNodeWithTag("bottom-nav-editor").performClick()
        composeRule.onNodeWithTag("home-continue").performScrollTo().performClick()
        composeRule.waitUntil(10_000){runCatching{composeRule.onNodeWithTag("ai-chat-composer").assertIsDisplayed()}.isSuccess}
        composeRule.onAllNodesWithTag("ai-floating-button").assertCountEquals(0)
    }
}
