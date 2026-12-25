package com.astracode.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class EditorFindPanelUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowLargeTextPanelKeepsCloseAndNavigationWithoutFloatingTools() {
        var open by mutableStateOf(true)
        var query by mutableStateOf("target")
        var replacement by mutableStateOf("answer")
        var readOnly by mutableStateOf(true)
        var next = 0
        var previous = 0
        var replaceOne = 0
        var replaceAll = 0
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                AstraCodeTheme {
                    Box(Modifier.width(240.dp).height(340.dp)) {
                        if (open) EditorFindPanel(
                            query = query, replacement = replacement, matches = 2, readOnly = readOnly,
                            message = "", onQueryChange = { query = it }, onReplacementChange = { replacement = it },
                            onClose = { open = false }, onNext = { next++ }, onPrevious = { previous++ },
                            onReplaceOne = { replaceOne++ }, onReplaceAll = { replaceAll++ },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("editor-find-input").assertIsDisplayed().assertTextContains("target")
        val close = compose.onNodeWithTag("editor-find-close").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close find and replace").assertIsDisplayed()
        val bounds = close.getUnclippedBoundsInRoot()
        assertTrue(bounds.right - bounds.left >= 48.dp && bounds.bottom - bounds.top >= 48.dp)
        compose.onNodeWithContentDescription("Next match").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Previous match").assertIsDisplayed().performClick()
        compose.onNodeWithTag("editor-find-count").assertTextContains("2 matches")
        compose.onNodeWithTag("editor-replace-one").assertIsNotEnabled()
        compose.onNodeWithTag("editor-replace-all").assertIsNotEnabled()
        compose.runOnIdle { readOnly = false }
        compose.onNodeWithTag("editor-replace-one").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("editor-replace-all").performScrollTo().assertIsDisplayed().performClick()
        // The close control is outside the scrolled body, remains accessible,
        // and delegates a dismissal without mutating the query or replacement.
        close.assertIsDisplayed().performClick()
        compose.onNodeWithTag("editor-find-panel").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("target", query)
            assertEquals("answer", replacement)
            assertEquals(1, next)
            assertEquals(1, previous)
            assertEquals(1, replaceOne)
            assertEquals(1, replaceAll)
        }
    }
}
