package com.astracode.app

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class VirtualizedEditorKeyboardUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun physicalTabAndPasteUseCaretInAcceptedTextIncludingEofReplacement(){
        var editor by mutableStateOf(TextFieldValue("end",selection=TextRange(3)))
        var allowEdit=true
        var seedClipboard: (String)->Unit = {}
        var restoreClipboard:()->Unit={}
        try{
            compose.setContent{
                AstraCodeTheme{
                    val clipboard=LocalClipboardManager.current
                    DisposableEffect(clipboard){
                        val original=clipboard.getText()
                        seedClipboard={value->clipboard.setText(AnnotatedString(value))}
                        restoreClipboard={clipboard.setText(original?:AnnotatedString(""))}
                        onDispose{restoreClipboard()}
                    }
                    Box(Modifier.fillMaxSize()){
                        VirtualizedCodeEditor(
                            value=editor,path="fixture.txt",
                            onValueChange={editor=it;true},
                            onTextEdit={start,end,replacement->
                                if(allowEdit)editor.text.replaceRange(start,end,replacement) else null
                            },
                            onHistoryAction={null},onLspAction={},readOnly=false,wordWrapEnabled=true,
                            focusRequester=remember{FocusRequester()},
                            interactionSource=remember{MutableInteractionSource()},
                            textColor=MaterialTheme.colorScheme.onSurface,cursorColor=MaterialTheme.colorScheme.primary,
                            appearance=LocalEditorAppearance(syntax=false),
                        )
                    }
                }
            }
            val line=compose.onNodeWithTag("virtual-editor-line-0").assertIsDisplayed()
            line.performClick()
            line.performSemanticsAction(SemanticsActions.SetSelection){it(3,3,true)}
            line.assertIsFocused()
            line.performKeyInput{pressKey(Key.Tab)}
            compose.runOnIdle{
                assertEquals("end    ",editor.text)
                assertEquals(TextRange(7),editor.selection)
                seedClipboard("XY")
            }
            fun paste(){
                line.performKeyInput{
                    keyDown(Key.CtrlLeft)
                    pressKey(Key.V)
                    keyUp(Key.CtrlLeft)
                }
            }
            paste()
            compose.runOnIdle{
                assertEquals("end    XY",editor.text)
                assertEquals(TextRange(9),editor.selection)
                seedClipboard("Z😀")
            }
            line.performSemanticsAction(SemanticsActions.SetSelection){it(7,9,true)}
            paste()
            compose.runOnIdle{
                assertEquals("end    Z😀",editor.text)
                assertEquals(TextRange(10),editor.selection)
                // Rejected edits must not move the current source caret.
                allowEdit=false
            }
            line.performKeyInput{pressKey(Key.Tab)}
            compose.runOnIdle{
                assertEquals("end    Z😀",editor.text)
                assertEquals(TextRange(10),editor.selection)
            }
        }finally{
            compose.runOnIdle{restoreClipboard()}
        }
    }
}
