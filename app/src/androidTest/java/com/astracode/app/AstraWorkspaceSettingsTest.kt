package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.astracode.ui.theme.AstraCodeTheme
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import com.astracode.ui.screens.FileOrder
import org.junit.Assert.*
import org.junit.Test

class AstraWorkspaceSettingsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun mascotHandoffShowsValidatedDependencyChanges() {
        val tasks = listOf(Assignment("Build data",listOf("Data.kt")),Assignment("Build UI",listOf("Ui.kt"),setOf(1)))
        val graph = missionAssignmentGraph(tasks,assignmentWaves(tasks,2))
        var state by mutableStateOf(MissionState(MissionSpec(),"Goal","id",phase = MissionPhase.IMPLEMENT,assignmentGraph = graph))
        compose.setContent {
            AstraCodeTheme { androidx.compose.foundation.layout.Column { MissionAssignmentGraphPanel(state,true) } }
        }
        compose.onNodeWithTag("mission-dependency-graph").performClick()
        compose.onNodeWithText("Waiting for source proposal").assertExists()
        compose.runOnIdle { state = state.copy(validatedWorkers = setOf(0),wave=1) }
        compose.onNodeWithText("Prerequisite proposal available").assertExists()
        compose.runOnIdle { state = state.copy(validatedWorkers = setOf(0,1)) }
        compose.onNodeWithText("Dependent proposal validated").assertExists()
    }

    @Test fun buildProblemGuidanceExpandsWithoutReplacingSourceNavigation() {
        val problem = com.astracode.buildengine.BuildDiagnostic("src/One.kt", 4, 2,
            com.astracode.buildengine.BuildDiagnosticSeverity.ERROR, "Unresolved reference: Widget", "fixture")
        var opened: com.astracode.buildengine.BuildDiagnostic? = null
        compose.setContent { AstraCodeTheme { androidx.compose.foundation.layout.Column { BuildProblems(listOf(problem)) { opened = it } } } }
        compose.onNodeWithText("Suggested check").performClick()
        compose.onNodeWithText("Check the highlighted identifier, its import and the dependency that defines it.").assertExists()
        compose.runOnIdle { assertNull(opened) }
        compose.onNodeWithTag("build-problem-src/One.kt:4:2").performClick()
        compose.runOnIdle { assertEquals(problem, opened) }
    }

    @Test fun switchingDesignPaletteDoesNotReplaceRememberedInput() {
        val design = mutableStateOf(ScreenDesign(DesignScreen.Editor))
        compose.setContent {
            AstraScreenDesign(design.value) {
                var draft by remember { mutableStateOf("") }
                OutlinedTextField(draft, { draft = it }, modifier = Modifier.testTag("desktop-design-draft"))
            }
        }
        compose.onNodeWithTag("desktop-design-draft").performTextInput("Keep this draft")
        compose.runOnIdle { design.value = design.value.copy(palette = DesignPalette.HighContrast) }
        compose.onNodeWithTag("desktop-design-draft").assertTextEquals("Keep this draft")
    }

    @Test fun dialogSwitchAndReopenRestoreOnlyTheUnappliedPreview() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("astra-design-dialog-draft-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        var opened by mutableStateOf(true)
        var store by mutableStateOf(AstraDesignStore(prefs, "dialog"))
        compose.setContent {
            AstraCodeTheme { if (opened) AstraUiDesigner(store) { opened = false } }
        }
        compose.onNodeWithText("Zoom in").performScrollTo().performClick()
        compose.onNodeWithTag("design-screen-Chat").performScrollTo().performClick()
        compose.onNodeWithTag("design-screen-Editor").performScrollTo().performClick()
        compose.onNodeWithText("Text zoom: 105%").assertExists()
        compose.onNodeWithTag("astra-designer-close").performClick()
        compose.runOnIdle {
            assertEquals(100, store[DesignScreen.Editor].zoom)
            store = AstraDesignStore(prefs, "dialog")
            opened = true
        }
        compose.onNodeWithText("Text zoom: 105%").assertExists()
        compose.onNodeWithTag("design-discard-preview").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Text zoom: 100%").assertExists()
        compose.runOnIdle {
            assertNull(store.draft(DesignScreen.Editor))
            assertEquals(100, store[DesignScreen.Editor].zoom)
        }
        compose.onNodeWithTag("astra-designer-close").performClick()
    }

    @Test fun previewDraftRemainsSeparateFromActiveDesignAndUndo() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("astra-design-draft-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val screen = DesignScreen.Editor
        val initial = ScreenDesign(screen)
        val draft = initial.copy(zoom = 120)
        val store = AstraDesignStore(prefs, "first")
        store.saveDraft(draft)
        val reopened = AstraDesignStore(prefs, "first")
        assertEquals(initial, reopened[screen])
        assertEquals(draft, reopened.draft(screen))
        assertFalse(reopened.canUndo(screen))
        assertNull(reopened.draft(DesignScreen.Chat))
        assertNull(AstraDesignStore(prefs, "second").draft(screen))
        reopened.discardDraft(screen)
        assertNull(AstraDesignStore(prefs, "first").draft(screen))
        reopened.saveDraft(draft)
        reopened.apply(draft)
        assertNull(AstraDesignStore(prefs, "first").draft(screen))
        assertEquals(draft, AstraDesignStore(prefs, "first")[screen])
        reopened.saveDraft(draft.copy(zoom = 125))
        assertTrue(reopened.undo(screen))
        assertEquals(initial, AstraDesignStore(prefs, "first")[screen])
        assertNull(AstraDesignStore(prefs, "first").draft(screen))
    }

    @Test fun terminalMascotReflectsReviewAndRealBusyStateWithoutApi(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val terminal=EmbeddedTerminal(context,context.cacheDir)
        var reviewing by mutableStateOf(true)
        var busy by mutableStateOf(false)
        var options by mutableStateOf(AstraWorkspaceOptions())
        try{
            compose.setContent{
                AstraCodeTheme{TerminalWindow("Fixture",context.cacheDir.absolutePath,"Test shell",true,
                    "",{},"",{},busy,reviewing,{},"",{},terminal,false,options=options)}
            }
            compose.onNodeWithContentDescription("AstraBot, Waiting").assertExists()
            compose.runOnIdle{reviewing=false;busy=true}
            compose.onNodeWithContentDescription("AstraBot, Terminal").assertExists()
            compose.runOnIdle{busy=false;options=options.copy(terminalMascot=false)}
            compose.onNodeWithTag("terminal-astrabot").assertDoesNotExist()
        }finally{terminal.close()}
    }

    @Test fun settingsAndDesignArePersistedAndScoped() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("astra-workspace-ui-unit", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val first = AstraWorkspaceSettings(prefs, "first")
        assertEquals(AstraWorkspaceOptions(), first.options)
        val set = first.options.copy(tabSpaces = 4, compactMinimap = true, parallelComparisonLimit = 1, explorerSort = FileOrder.NAME, explorerDotfiles = false,
            terminalScrollback = 5000, terminalFont = 17, terminalQuickKeys = false, terminalMascot=false, chatTokens = false, idleGestures = false)
        first.save(set)
        assertEquals(set, AstraWorkspaceSettings(prefs, "first").options)
        assertEquals(AstraWorkspaceOptions(), AstraWorkspaceSettings(prefs, "second").options)
        val designs = AstraDesignStore(prefs, "first")
        val initial = designs[DesignScreen.Editor]
        designs.apply(initial.move("find", -2).visible("snippets",false).copy(zoom=110))
        val reopened = AstraDesignStore(prefs, "first")
        assertEquals(listOf("find", "source"), reopened[DesignScreen.Editor].visibleOrder)
        assertEquals(110, reopened[DesignScreen.Editor].zoom)
        assertTrue(reopened.canUndo(DesignScreen.Editor))
        assertTrue(reopened.undo(DesignScreen.Editor))
        assertFalse(reopened.undo(DesignScreen.Editor))
        assertEquals(initial, AstraDesignStore(prefs, "first")[DesignScreen.Editor])
        assertEquals(ScreenDesign(DesignScreen.Chat), reopened[DesignScreen.Chat])
    }
}
