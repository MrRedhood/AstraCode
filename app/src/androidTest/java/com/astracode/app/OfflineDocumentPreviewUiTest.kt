package com.astracode.app
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import org.junit.Test
class OfflineDocumentPreviewUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun liveJsonPreviewObservesEditedBufferWithoutWriting(){
        var source by mutableStateOf("""{"x":1}""")
        var closed=false
        compose.setContent{com.astracode.ui.theme.AstraCodeTheme{LiveOfflineDocumentPreview("f.json",source){closed=true}}}
        compose.waitUntil(5000){compose.onAllNodesWithText("x · number · 1",substring=true).fetchSemanticsNodes().isNotEmpty()}
        compose.runOnIdle{source="""{"x":7}"""}
        compose.waitUntil(5000){compose.onAllNodesWithText("x · number · 7",substring=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Close preview").performClick()
        compose.runOnIdle{org.junit.Assert.assertTrue(closed)}
    }
}
