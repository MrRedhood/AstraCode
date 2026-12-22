package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import com.astracode.ui.screens.FileOrder
import org.junit.Assert.*
import org.junit.Test

class AstraWorkspaceSettingsTest {
    @get:Rule val compose = createComposeRule()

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

    @Test fun settingsAndDesignArePersistedAndScoped() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("astra-workspace-ui-unit", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val first = AstraWorkspaceSettings(prefs, "first")
        assertEquals(AstraWorkspaceOptions(), first.options)
        val set = first.options.copy(tabSpaces = 4, compactMinimap = true, parallelComparisonLimit = 1, explorerSort = FileOrder.NAME, explorerDotfiles = false,
            terminalScrollback = 5000, terminalFont = 17, terminalQuickKeys = false, chatTokens = false, idleGestures = false)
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
