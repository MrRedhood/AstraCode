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
        compose.setContent{
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                com.astracode.ui.theme.AstraCodeTheme{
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
        val pane=compose.onNodeWithTag("compact-editor-toolbar").getUnclippedBoundsInRoot()
        for(tag in listOf("editor-command-palette","editor-multi-select","editor-cursor-pad")){
            val action=compose.onNodeWithTag(tag).assertIsDisplayed()
            val b=action.getUnclippedBoundsInRoot()
            assertTrue("48dp minimum target: "+tag,b.bottom-b.top>=48.dp&&b.right-b.left>=48.dp)
            assertTrue("No essential control leaves compact pane: "+tag,b.left>=pane.left&&b.right<=pane.right)
        }
        val cursor=compose.onNodeWithTag("editor-cursor-pad")
        val actions=cursor.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle{
            assertTrue(actions.single{it.label=="Move cursor right"}.action())
            assertEquals(TextRange(2),value.selection)
            assertEquals("abc",value.text)
        }
        compose.onNodeWithTag("editor-command-palette").performTouchInput{click(center)}
        compose.onNodeWithTag("editor-command-search").performTextInput("Find and replace")
        compose.waitUntil(5000){
            runCatching{compose.onNodeWithText("Find and replace").assertIsDisplayed();true}.getOrDefault(false)
        }
        compose.onNodeWithText("Find and replace").performTouchInput{click(center)}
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
        try{
            EditorAppearancePrefs.save(context,prior.copy(symbols=LocalEditorAppearance().symbols))
            compose.setContent{
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,if(narrow)2f else 1f)){
                    com.astracode.ui.theme.AstraCodeTheme{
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
            val pane=compose.onNodeWithTag("editor-key-pane").getUnclippedBoundsInRoot()
            for(tag in listOf("insert-snippet","source-tools","editor-find-action")){
                val action=compose.onNodeWithTag(tag).assertIsDisplayed()
                val b=action.getUnclippedBoundsInRoot()
                assertTrue("Wrapped custom action remains entirely inside pane: "+tag,b.left>=pane.left&&b.right<=pane.right)
                assertTrue(b.bottom-b.top>=48.dp&&b.right-b.left>=48.dp)
            }
            source.assertTextContains("Refactor tools").performTouchInput{click(center)}
            find.performTouchInput{click(center)}
            compose.runOnIdle{
                assertEquals(2,sourceCalls)
                assertEquals(2,findCalls)
                assertEquals("abc    ",value.text)
            }
        }finally{EditorAppearancePrefs.save(context,prior)}
    }
}
