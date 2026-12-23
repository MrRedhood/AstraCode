package com.astracode.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.editor.EditorDiagnostic
import com.astracode.editor.EditorDiagnosticsUpdate
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LiveLspDiagnosticsUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun confirmedRangeJumpsAndUnversionedRangeNeverPretendsToBeExact() {
        val source=LspDiagnosticSource("Main.kt","file:///Main.kt",2,"Aह😀B")
        val update=EditorDiagnosticsUpdate(source.uri,2,true,listOf(EditorDiagnostic(source.uri,4,8,
            EditorDiagnostic.Severity.ERROR,"Error")))
        var jump:Pair<Int,Int>?=null
        compose.setContent {
            AstraCodeTheme {
                LiveLspDiagnosticsPanel(requireNotNull(liveLspDiagnosticReceipt(source,update)),source.path,source.source){a,b->jump=a to b}
            }
        }
        compose.onNodeWithTag("live-lsp-diagnostics-toggle").performClick()
        compose.onNodeWithTag("live-lsp-diagnostic-0").performClick()
        compose.runOnIdle { assertEquals(2 to 4,jump) }
    }
    @Test fun noJumpForUnconfirmedServerDocumentVersion() {
        val source=LspDiagnosticSource("Main.kt","file:///Main.kt",2,"abc")
        val update=EditorDiagnosticsUpdate(source.uri,2,false,listOf(EditorDiagnostic(source.uri,0,1,
            EditorDiagnostic.Severity.ERROR,"Unversioned")))
        compose.setContent {
            AstraCodeTheme {
                LiveLspDiagnosticsPanel(requireNotNull(liveLspDiagnosticReceipt(source,update)),source.path,source.source){_,_->error("Must not jump")}
            }
        }
        compose.onNodeWithTag("live-lsp-diagnostics-toggle").performClick()
        compose.onNodeWithText("Language server did not confirm",substring=true).assertIsDisplayed()
        compose.onNodeWithTag("live-lsp-diagnostic-0").assertDoesNotExist()
    }
}
