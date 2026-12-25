package com.astracode.app
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
class EditorGesturePadUiTest{
    @get:Rule val compose=createComposeRule()
    private fun assertExactCommandQuery(displayed:AnnotatedString,input:AnnotatedString,expected:String){
        assertEquals("Displayed command query",expected,displayed.text)
        assertEquals("Raw command query",expected,input.text)
    }

    @Test fun commandQueryContentIgnoresImeDecorationButRejectsDifferentText(){
        val expected="Find and replace"
        val plain=AnnotatedString(expected)
        val composed=AnnotatedString(expected,spanStyles=listOf(AnnotatedString.Range(
            SpanStyle(textDecoration=TextDecoration.Underline),0,expected.length)))
        // This recreates the failing comparison: the text is identical but
        // the IME underline is a real additional annotation.
        assertNotEquals(plain,composed)
        assertExactCommandQuery(composed,plain,expected)
        val bad=AnnotatedString(expected+"x")
        assertThrows(AssertionError::class.java){assertExactCommandQuery(bad,plain,expected)}
        assertThrows(AssertionError::class.java){assertExactCommandQuery(composed,bad,expected)}
    }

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
        compose.onNodeWithTag("editor-cursor-pad").assertIsDisplayed().performTouchInput{swipeLeft()}
        compose.waitUntil(5000){calls==1}
        compose.runOnIdle{assertEquals(1,calls)}
    }

    @Test fun compactLargeTextCommandsAndAccessibleCursorStayWithinPane(){
        var value=TextFieldValue("abc",TextRange(1))
        var found=0
        var targetPixels=0
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                com.astracode.ui.theme.AstraCodeTheme{
                    val actualDensity=LocalDensity.current
                    SideEffect{targetPixels=with(actualDensity){48.dp.roundToPx()}}
                    Box(Modifier.width(240.dp).testTag("compact-editor-toolbar")){
                        var current by remember{mutableStateOf(value)}
                        val session=remember{AdvancedEditorSession()}
                        AdvancedEditorToolbar("Main.kt",current,session,readOnly=false,smallBuffer=true,commit={current=it;value=it;true},
                            save={},find={found++},sourceTools={},lsp={},peek={},blameAvailable=false,blame={},preview={},noteRecords=null,
                            wrap={},appearance=LocalEditorAppearance(),history={},focus={},message={})
                    }
                }
            }
        }
        val pane=compose.onNodeWithTag("compact-editor-toolbar").fetchSemanticsNode().boundsInRoot
        assertTrue(targetPixels>0)
        for(tag in listOf("editor-command-palette","editor-multi-select","editor-cursor-pad")){
            val action=compose.onNodeWithTag(tag).assertIsDisplayed()
            // Compare actual visible hit-surface pixels with Compose's own
            // 48dp rounding; subtracting converted Dp edges can lose a
            // fractional pixel on older Android displays.
            val bounds=action.fetchSemanticsNode().boundsInRoot
            assertTrue("48dp minimum target: $tag, expected ${targetPixels}px, got ${bounds.width} x ${bounds.height}",
                bounds.width>=targetPixels&&bounds.height>=targetPixels)
            assertTrue("No essential control leaves compact pane: "+tag,bounds.left>=pane.left&&bounds.right<=pane.right)
        }
        val cursor=compose.onNodeWithTag("editor-cursor-pad")
        val actions=cursor.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle{
            assertTrue(actions.single{it.label=="Move cursor right"}.action())
            assertEquals(TextRange(2),value.selection)
            assertEquals("abc",value.text)
        }
        compose.onNodeWithTag("editor-command-palette").performTouchInput{click(center)}
        val query=compose.onNodeWithTag("editor-command-search").assertIsDisplayed()
        query.performTextInput("Find and replace")
        // Legacy CoreTextField decorates active IME composition spans in
        // EditableText. AnnotatedString object equality compares those spans,
        // although the displayed characters are identical. Verify complete
        // visible and raw query strings from the same actual semantics node.
        val querySemantics=query.fetchSemanticsNode().config
        assertExactCommandQuery(querySemantics[SemanticsProperties.EditableText],
            querySemantics[SemanticsProperties.InputText],"Find and replace")
        // The search's EditableText and result label deliberately have the
        // same value. Select the actual result row, not an ambiguous text
        // match that can also resolve to the focused search field.
        compose.onNodeWithTag("editor-command-result-Save file").assertDoesNotExist()
        compose.onAllNodesWithTag("editor-command-result-Find and replace").assertCountEquals(1)
        compose.onNodeWithTag("editor-command-result-Find and replace").assertIsDisplayed().assertIsEnabled()
            .assertTextContains("Find and replace").performTouchInput{click(center)}
        compose.runOnIdle{assertEquals(1,found)}
        compose.onNodeWithTag("editor-command-palette").assertIsDisplayed()
    }

    @Test fun sourceFindAndTabRemainReachableWhileOnlySymbolsScroll(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=EditorAppearancePrefs.load(context)
        var value=TextFieldValue("abc",TextRange(3))
        var findCalls=0
        var sourceCalls=0
        var narrow by mutableStateOf(false)
        var targetPixels=0
        try{
            EditorAppearancePrefs.save(context,prior.copy(symbols=LocalEditorAppearance().symbols))
            compose.setContent{
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,if(narrow)2f else 1f)){
                    com.astracode.ui.theme.AstraCodeTheme{
                        val actualDensity=LocalDensity.current
                        SideEffect{targetPixels=with(actualDensity){48.dp.roundToPx()}}
                        Box(Modifier.width(if(narrow)240.dp else 360.dp).testTag("editor-key-pane")){
                            var current by remember{mutableStateOf(value)}
                            val shelf=remember{ExtensionShelf(context,"editor-key-geometry-fixture")}
                            val design=if(narrow)ScreenDesign(DesignScreen.Editor).relabel("source","Refactor tools")
                                else ScreenDesign(DesignScreen.Editor)
                            EditorKeys("Main.kt",current,shelf,onChange={current=it;value=it;true},sourceTools={sourceCalls++},
                                onFind={findCalls++},onError={fail(it)},design=design,tabSpaces=4)
                        }
                    }
                }
            }
            val find=compose.onNodeWithTag("editor-find-action").assertIsDisplayed()
            val source=compose.onNodeWithTag("source-tools").assertIsDisplayed()
            val sourceBefore=source.getUnclippedBoundsInRoot()
            val findBefore=find.getUnclippedBoundsInRoot()
            compose.onNodeWithText("Tab").assertIsDisplayed().performTouchInput{click(center)}
            compose.runOnIdle{assertEquals("abc    ",value.text);assertEquals(TextRange(7),value.selection)}
            val symbols=compose.onNodeWithTag("editor-symbol-tray").assertIsDisplayed()
            val beforeScroll=symbols.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()
            symbols.performTouchInput{swipeLeft()}
            compose.waitUntil(5000){symbols.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()>beforeScroll}
            source.assertIsDisplayed()
            find.assertIsDisplayed()
            assertEquals(sourceBefore,source.getUnclippedBoundsInRoot())
            assertEquals(findBefore,find.getUnclippedBoundsInRoot())
            find.performTouchInput{click(center)}
            source.performTouchInput{click(center)}
            compose.runOnIdle{
                assertEquals(1,findCalls)
                assertEquals(1,sourceCalls)
                narrow=true
            }
            val pane=compose.onNodeWithTag("editor-key-pane").fetchSemanticsNode().boundsInRoot
            assertTrue(targetPixels>0)
            for(tag in listOf("insert-snippet","source-tools","editor-find-action")){
                val action=compose.onNodeWithTag(tag).assertIsDisplayed().assertHasClickAction()
                val bounds=action.fetchSemanticsNode().boundsInRoot
                assertTrue("Wrapped custom action remains entirely inside pane: "+tag,bounds.left>=pane.left&&bounds.right<=pane.right)
                assertTrue("48dp clickable target: $tag, expected ${targetPixels}px, got ${bounds.width} x ${bounds.height}",
                    bounds.width>=targetPixels&&bounds.height>=targetPixels)
            }
            // Tap the actual outer target near each edge, not just the glyph.
            source.assertTextContains("Refactor tools").performTouchInput{click(centerLeft+androidx.compose.ui.geometry.Offset(2f,0f))}
            find.performTouchInput{click(centerRight-androidx.compose.ui.geometry.Offset(2f,0f))}
            compose.runOnIdle{
                assertEquals(2,sourceCalls)
                assertEquals(2,findCalls)
                assertEquals("abc    ",value.text)
            }
        }finally{EditorAppearancePrefs.save(context,prior)}
    }
}
