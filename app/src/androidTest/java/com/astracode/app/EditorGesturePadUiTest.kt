package com.astracode.app
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
class EditorGesturePadUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun configuredSwipeInvokesUndoExactlyOnce(){
        var calls=0
        compose.setContent{
            com.astracode.ui.theme.AstraCodeTheme{
                var value by remember{mutableStateOf(TextFieldValue("fun f(){}"))}
                val session=remember{AdvancedEditorSession()}
                AdvancedEditorToolbar("Main.kt",value,session,readOnly=false,smallBuffer=true,commit={value=it;true},
                    save={},find={},sourceTools={},lsp={},peek={},blameAvailable=false,blame={},preview={},noteRecords=null,
                    wrap={},appearance=LocalEditorAppearance(gestures=listOf("Undo","Cursor","Cursor","Cursor")),
                    history={redo->assertFalse(redo);calls++},focus={},message={})
            }
        }
        compose.onNodeWithTag("editor-cursor-pad").performScrollTo().performTouchInput{swipeLeft()}
        compose.waitUntil(5000){calls==1}
        compose.runOnIdle{assertEquals(1,calls)}
    }
}
