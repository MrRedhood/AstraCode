package com.astracode.app

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.Assert.assertTrue
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class ResponsiveLayoutUiTest {
    @get:Rule val compose = createComposeRule()
    @Test fun previewProvidesActualLogicalWidthToSavedLayoutAtEachPreset() {
        compose.setContent {
            AstraCodeTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ResponsiveLayoutPreview { BoxWithConstraints { Text("Logical width " + maxWidth.value.toInt()) } }
                }
            }
        }
        fun assertLogicalWidth(expected: Int) {
            val actual = compose.onNodeWithText("Logical width",substring=true).fetchSemanticsNode().config[SemanticsProperties.Text]
                .first().text.substringAfterLast(' ').toInt()
            assertTrue("Expected logical width $expected, got $actual",kotlin.math.abs(actual-expected) <= 2)
        }
        compose.onNodeWithTag("viewport-Phone").assertExists()
        assertLogicalWidth(360)
        compose.onNodeWithText("360 × 800 dp · Text 100%").assertExists()
        compose.onNodeWithTag("viewport-Tablet").performScrollTo().performClick()
        compose.onNodeWithText("800 × 1200 dp · Text 100%").assertExists()
        assertLogicalWidth(800)
        compose.onNodeWithTag("viewport-Unfolded").performScrollTo().performClick()
        compose.onNodeWithText("740 × 800 dp · Text 100%").assertExists()
        assertLogicalWidth(740)
        compose.onNodeWithText("Text 200%").performScrollTo().performClick()
        compose.onNodeWithText("740 × 800 dp · Text 200%").assertExists()
    }
}
