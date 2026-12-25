package com.astracode.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal const val VIRTUALIZED_EDITOR_THRESHOLD_CHARS = 64 * 1024

internal fun shouldUseVirtualizedEditor(sourceLength: Int): Boolean =
    sourceLength >= VIRTUALIZED_EDITOR_THRESHOLD_CHARS

/**
 * Indexes logical lines without building a String for every line.
 * Known edit ranges let normal typing rescan only the changed line; suffix offsets are shifted
 * in place. The document itself remains the authoritative source for saving and search.
 */
internal class VirtualLineIndex(initialText: String) {
    private var sourceText: String = initialText
    private var starts = IntArray(16)
    private var startCount = 1
    private val startsView: List<Int> = object : AbstractList<Int>() {
        override val size: Int get() = startCount

        override fun get(index: Int): Int {
            if (index !in 0 until startCount) throw IndexOutOfBoundsException("Line index: $index")
            return starts[index]
        }
    }

    init {
        starts[0] = 0
        appendStarts(initialText, 0, initialText.length, includeFinalEmptyLine = true)
    }

    val lineCount: Int get() = startCount

    fun lineStartsForSyntax(): List<Int> = startsView

    fun lineStart(lineIndex: Int): Int = starts[lineIndex.coerceIn(0, startCount - 1)]

    fun lineEnd(lineIndex: Int): Int {
        val index = lineIndex.coerceIn(0, startCount - 1)
        if (index == startCount - 1) return sourceText.length
        var end = starts[index + 1] - 1
        if (end > starts[index] && sourceText[end - 1] == '\r') end--
        return end
    }

    fun lineForOffset(offset: Int): Int {
        val target = offset.coerceIn(0, sourceText.length)
        var low = 0
        var high = startCount - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (starts[middle] <= target) low = middle + 1 else high = middle - 1
        }
        return high.coerceAtLeast(0)
    }

    fun update(
        newText: String,
        editStart: Int? = null,
        oldEditEnd: Int? = null,
        newEditEnd: Int? = null,
    ) {
        if (newText === sourceText) return
        if (newText == sourceText) {
            sourceText = newText
            return
        }

        val validHint = editStart != null && oldEditEnd != null && newEditEnd != null &&
            editStart in 0..sourceText.length &&
            oldEditEnd in editStart..sourceText.length &&
            newEditEnd in editStart..newText.length &&
            newText.length - sourceText.length == newEditEnd - oldEditEnd

        val start: Int
        val oldEnd: Int
        val newEnd: Int
        if (validHint) {
            start = editStart!!
            oldEnd = oldEditEnd!!
            newEnd = newEditEnd!!
        } else {
            var prefix = 0
            val sharedLimit = minOf(sourceText.length, newText.length)
            while (prefix < sharedLimit && sourceText[prefix] == newText[prefix]) prefix++
            var suffix = 0
            while (
                suffix < sourceText.length - prefix &&
                suffix < newText.length - prefix &&
                sourceText[sourceText.length - suffix - 1] == newText[newText.length - suffix - 1]
            ) suffix++
            start = prefix
            oldEnd = sourceText.length - suffix
            newEnd = newText.length - suffix
        }

        val lineBeforeEdit = lineForOffset(start)
        val scanStart = starts[lineBeforeEdit]
        val firstReusableIndex = upperBound(oldEnd)
        val reusableOldOffset = if (firstReusableIndex < startCount) starts[firstReusableIndex] else null
        val delta = newEnd - oldEnd
        val reusableNewOffset = reusableOldOffset?.plus(delta)
        val scanLimit = reusableNewOffset ?: newText.length
        val replacementStarts = ArrayList<Int>()
        var cursor = scanStart
        while (cursor < newText.length) {
            val newline = newText.indexOf('\n', cursor)
            if (newline < 0) break
            val nextStart = newline + 1
            if (reusableNewOffset != null && nextStart >= scanLimit) break
            replacementStarts += nextStart
            cursor = nextStart
            if (reusableNewOffset == null && nextStart == newText.length) break
        }

        val removeFrom = lineBeforeEdit + 1
        val removeUntil = firstReusableIndex.coerceIn(removeFrom, startCount)
        val removedCount = removeUntil - removeFrom
        val oldCount = startCount
        val newCount = oldCount - removedCount + replacementStarts.size
        ensureCapacity(newCount)
        if (replacementStarts.size != removedCount) {
            starts.copyInto(
                destination = starts,
                destinationOffset = removeFrom + replacementStarts.size,
                startIndex = removeUntil,
                endIndex = oldCount,
            )
        }
        replacementStarts.forEachIndexed { offsetIndex, lineStart ->
            starts[removeFrom + offsetIndex] = lineStart
        }
        startCount = newCount

        val suffixStart = removeFrom + replacementStarts.size
        for (index in suffixStart until startCount) starts[index] += delta
        sourceText = newText
    }

    private fun upperBound(offset: Int): Int {
        var low = 0
        var high = startCount
        while (low < high) {
            val middle = (low + high) ushr 1
            if (starts[middle] <= offset) low = middle + 1 else high = middle
        }
        return low
    }

    private fun ensureCapacity(required: Int) {
        if (required <= starts.size) return
        var capacity = starts.size
        while (capacity < required) capacity = (capacity * 2).coerceAtLeast(required)
        starts = starts.copyOf(capacity)
    }

    private fun appendStarts(text: String, start: Int, end: Int, includeFinalEmptyLine: Boolean) {
        var cursor = start
        while (cursor < end) {
            val newline = text.indexOf('\n', cursor)
            if (newline < 0 || newline >= end) break
            val nextStart = newline + 1
            if (includeFinalEmptyLine || nextStart < end) {
                ensureCapacity(startCount + 1)
                starts[startCount++] = nextStart
            }
            cursor = nextStart
        }
    }
}

internal fun insertedTextFromLineChange(oldLine: String, changedLine: String): String {
    var prefix = 0
    val prefixLimit = minOf(oldLine.length, changedLine.length)
    while (prefix < prefixLimit && oldLine[prefix] == changedLine[prefix]) prefix++
    var suffix = 0
    while (
        suffix < oldLine.length - prefix &&
        suffix < changedLine.length - prefix &&
        oldLine[oldLine.length - suffix - 1] == changedLine[changedLine.length - suffix - 1]
    ) suffix++
    return changedLine.substring(prefix, changedLine.length - suffix)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun VirtualizedCodeEditor(
    value: TextFieldValue,
    path: String,
    onValueChange: (TextFieldValue) -> Boolean,
    onTextEdit: (Int, Int, String) -> String?,
    onHistoryAction: (Boolean) -> String?,
    onLspAction: (Boolean) -> Unit,
    readOnly: Boolean,
    wordWrapEnabled: Boolean,
    focusRequester: FocusRequester,
    interactionSource: MutableInteractionSource,
    textColor: Color,
    cursorColor: Color,
    modifier: Modifier = Modifier,
    testTag: String = "file-editor-input",
    fontSizeSp: Int = 14,
    appearance: LocalEditorAppearance = LocalEditorAppearance(),
) {
    val source = value.text
    val clipboardManager = LocalClipboardManager.current
    val lineIndex = remember(path) { VirtualLineIndex(source) }
    lineIndex.update(source)
    val listState = rememberLazyListState()
    val activeLine = lineIndex.lineForOffset(value.selection.end.coerceIn(0, source.length))
    val syntaxLines by remember(listState, lineIndex) {
        derivedStateOf {
            val visibleItems = listState.layoutInfo.visibleItemsInfo
            val firstVisible = listState.firstVisibleItemIndex + 1
            val lastVisible = (visibleItems.lastOrNull()?.index ?: listState.firstVisibleItemIndex) + 1
            syntaxHighlightWindow(firstVisible, lastVisible, lineIndex.lineCount)
        }
    }
    val syntaxSpans = remember(path, source, syntaxLines,appearance) {
        if(appearance.syntax)findSyntaxHighlightSpans(source, path, syntaxLines, lineIndex.lineStartsForSyntax()) else emptyList()
    }
    var hasInitializedCaretLine by remember(path) { mutableStateOf(false) }
    val allowDecorativeMotion=LocalAstraMotionAllowed.current

    LaunchedEffect(activeLine, lineIndex.lineCount) {
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.none { it.index == activeLine }) {
            if(allowDecorativeMotion)listState.animateScrollToItem(activeLine.coerceIn(0,lineIndex.lineCount-1))
            else listState.scrollToItem(activeLine.coerceIn(0,lineIndex.lineCount-1))
        }
        if (!hasInitializedCaretLine) {
            hasInitializedCaretLine = true
            return@LaunchedEffect
        }
        withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
    }

    val editorColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = textColor,
        unfocusedTextColor = textColor,
        cursorColor = cursorColor,
    )

    OutlinedTextFieldDefaults.DecorationBox(
        value = source,
        innerTextField = {
            LazyColumn(
                state = listState,
                modifier = modifier.fillMaxSize().testTag(testTag),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                items(
                    count = lineIndex.lineCount,
                    key = { it },
                    contentType = { "source-line" },
                ) { lineNumber ->
                    val lineStart = lineIndex.lineStart(lineNumber)
                    val lineEnd = lineIndex.lineEnd(lineNumber)
                    val lineText = source.substring(lineStart, lineEnd)
                    val lineSyntaxSpans = remember(syntaxSpans, lineStart, lineEnd) {
                        syntaxSpans.asSequence()
                            .filter { it.start < lineEnd && it.end > lineStart }
                            .map { span ->
                                SyntaxHighlightSpan(
                                    start = (span.start - lineStart).coerceIn(0, lineText.length),
                                    end = (span.end - lineStart).coerceIn(0, lineText.length),
                                    style = appearance.syntaxStyle(span.style),
                                )
                            }
                            .filter { it.end > it.start }
                            .toList()
                    }
                    val highlightedLine = remember(lineText, lineSyntaxSpans) {
                        val builder = AnnotatedString.Builder()
                        builder.append(lineText)
                        lineSyntaxSpans.forEach { span ->
                            builder.addStyle(span.style, span.start, span.end)
                        }
                        builder.toAnnotatedString()
                    }
                    val localSelection = TextRange(
                        (value.selection.start - lineStart).coerceIn(0, lineText.length),
                        (value.selection.end - lineStart).coerceIn(0, lineText.length),
                    )
                    val localComposition = value.composition?.let { composition ->
                        TextRange(
                            (composition.start - lineStart).coerceIn(0, lineText.length),
                            (composition.end - lineStart).coerceIn(0, lineText.length),
                        )
                    }
                    val isCaretLine = lineNumber == activeLine
                    val blockCell=localSelection.end.takeIf{
                        appearance.cursor=="Block"&&isCaretLine&&localSelection.collapsed&&localComposition==null&&
                            lineText.getOrNull(it)?.let{char->!Character.isSurrogate(char)}==true
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        if(appearance.showNumbers(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp>=680)){
                            androidx.compose.material3.Text((lineNumber+1).toString(),Modifier.width(48.dp),
                                style=MaterialTheme.typography.labelSmall)
                        }
                        BasicTextField(
                            value = TextFieldValue(highlightedLine, localSelection, localComposition),
                            onValueChange = { changedLineValue ->
                                if (readOnly) return@BasicTextField
                                val changedText = changedLineValue.text
                                val selection = value.selection
                                if (changedText == lineText) {
                                    val nextSelection = TextRange(
                                        lineStart + changedLineValue.selection.start,
                                        lineStart + changedLineValue.selection.end,
                                    )
                                    val nextComposition = changedLineValue.composition?.let {
                                        TextRange(lineStart + it.start, lineStart + it.end)
                                    }
                                    onValueChange(value.copy(selection = nextSelection, composition = nextComposition))
                                } else {
                                    val crossesLines = selection.min < lineStart || selection.max > lineEnd
                                    val nextSelection: TextRange
                                    val nextComposition: TextRange?
                                    val editStart: Int
                                    val oldEditEnd: Int
                                    val insertedText: String
                                    if (crossesLines) {
                                        insertedText = insertedTextFromLineChange(lineText, changedText)
                                        editStart = selection.min.coerceIn(0, source.length)
                                        oldEditEnd = selection.max.coerceIn(editStart, source.length)
                                        nextSelection = TextRange(editStart + insertedText.length)
                                        nextComposition = null
                                    } else {
                                        insertedText = changedText
                                        editStart = lineStart
                                        oldEditEnd = lineEnd
                                        nextSelection = TextRange(
                                            lineStart + changedLineValue.selection.start,
                                            lineStart + changedLineValue.selection.end,
                                        )
                                        nextComposition = changedLineValue.composition?.let {
                                            TextRange(lineStart + it.start, lineStart + it.end)
                                        }
                                    }
                                    val updatedText = onTextEdit(editStart, oldEditEnd, insertedText)
                                        ?: return@BasicTextField
                                    val nextValue = TextFieldValue(
                                        updatedText,
                                        selection = nextSelection,
                                        composition = nextComposition,
                                    )
                                    if (onValueChange(nextValue)) {
                                        lineIndex.update(
                                            updatedText,
                                            editStart,
                                            oldEditEnd,
                                            editStart + insertedText.length,
                                        )
                                    }
                                }
                            },
                            readOnly = readOnly,
                            textStyle = appearance.style(MaterialTheme.typography.bodyMedium.copy(
                                color = textColor,
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSizeSp.sp,
                            )),
                            cursorBrush = SolidColor(if(blockCell!=null)Color.Transparent else cursorColor),
                            visualTransformation = VisualTransformation { original ->
                                val marked=AnnotatedString(appearance.glyphs(original.text),original.spanStyles,original.paragraphStyles)
                                val builder=AnnotatedString.Builder(marked)
                                blockCell?.takeIf{it in 0 until marked.length}?.let{
                                    builder.addStyle(androidx.compose.ui.text.SpanStyle(background=cursorColor.copy(alpha=.5f)),it,it+1)
                                }
                                androidx.compose.ui.text.input.TransformedText(builder.toAnnotatedString(),androidx.compose.ui.text.input.OffsetMapping.Identity)
                            },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                keyboardType = KeyboardType.Text,
                                autoCorrectEnabled = false,
                            ),
                            singleLine = false,
                            maxLines = if (wordWrapEnabled) Int.MAX_VALUE else 1,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("virtual-editor-line-"+lineNumber)
                                .then(if (isCaretLine) Modifier.focusRequester(focusRequester) else Modifier)
                                .onPreviewKeyEvent { event ->
                                    handleVirtualEditorKey(
                                        event = event,
                                        lineNumber = lineNumber,
                                        lineStart = lineStart,
                                        lineEnd = lineEnd,
                                        lineText = lineText,
                                        value = value,
                                        lineIndex = lineIndex,
                                        clipboardManager = clipboardManager,
                                        readOnly = readOnly,
                                        onValueChange = { next -> onValueChange(next) },
                                        onHistoryAction = onHistoryAction,
                                        onLspAction = onLspAction,
                                        onTextEdit = { nextSelection, editStart, oldEnd, replacement ->
                                            val updatedText = onTextEdit(editStart, oldEnd, replacement)
                                            if (updatedText != null) {
                                                lineIndex.update(
                                                    updatedText,
                                                    editStart,
                                                    oldEnd,
                                                    editStart + replacement.length,
                                                )
                                                onValueChange(virtualKeyboardEditValue(updatedText,nextSelection))
                                            }
                                        },
                                    )
                                },
                        )
                    }
                }
            }
        },
        enabled = true,
        singleLine = false,
        visualTransformation = VisualTransformation.None,
        interactionSource = interactionSource,
        label = null,
        placeholder = null,
        contentPadding = PaddingValues(0.dp),
        colors = editorColors,
        container = {},
    )
}

/** Construct the editor value only against accepted new text; the new
 * caret may be beyond the previous buffer (for example a paste at EOF). */
internal fun virtualKeyboardEditValue(updatedText: String,selection: TextRange): TextFieldValue =
    TextFieldValue(updatedText,selection=selection,composition=null)

private fun handleVirtualEditorKey(
    event: KeyEvent,
    lineNumber: Int,
    lineStart: Int,
    lineEnd: Int,
    lineText: String,
    value: TextFieldValue,
    lineIndex: VirtualLineIndex,
    clipboardManager: ClipboardManager,
    readOnly: Boolean,
    onValueChange: (TextFieldValue) -> Unit,
    onTextEdit: (TextRange, Int, Int, String) -> Unit,
    onHistoryAction: (Boolean) -> String?,
    onLspAction: (Boolean) -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (event.key == Key.F12) {
        onLspAction(event.isShiftPressed)
        return true
    }
    val source = value.text
    val selection = value.selection
    val collapsed = selection.collapsed
    val caret = selection.end.coerceIn(0, source.length)

    fun applyEdit(start: Int, end: Int, replacement: String, nextSelection: TextRange) {
        // Keep the raw range until the accepted edit returns the new text.
        // TextFieldValue would clamp an insertion's new caret against the
        // old source length, especially at EOF on physical Tab or paste.
        onTextEdit(nextSelection,start,end,replacement)
    }

    if (event.isCtrlPressed && event.key == Key.A) {
        onValueChange(value.copy(selection = TextRange(0, source.length), composition = null))
        return true
    }
    if (event.isCtrlPressed && event.key == Key.C && !collapsed) {
        clipboardManager.setText(AnnotatedString(source.substring(selection.min, selection.max)))
        return true
    }
    if (readOnly) return false
    if (event.isCtrlPressed && (event.key == Key.Z || event.key == Key.Y)) {
        val redo = event.key == Key.Y || event.isShiftPressed
        val restoredText = onHistoryAction(redo) ?: return false
        val nextSelection = TextRange(
            selection.start.coerceIn(0, restoredText.length),
            selection.end.coerceIn(0, restoredText.length),
        )
        lineIndex.update(restoredText)
        onValueChange(value.copy(text = restoredText, selection = nextSelection, composition = null))
        return true
    }
    if (event.isCtrlPressed && event.key == Key.X && !collapsed) {
        val start = selection.min.coerceIn(0, source.length)
        val end = selection.max.coerceIn(start, source.length)
        clipboardManager.setText(AnnotatedString(source.substring(start, end)))
        applyEdit(start, end, "", TextRange(start))
        return true
    }
    if (event.isCtrlPressed && event.key == Key.V) {
        val pasted = clipboardManager.getText()?.text ?: return false
        val start = selection.min.coerceIn(0, source.length)
        val end = selection.max.coerceIn(start, source.length)
        applyEdit(start, end, pasted, TextRange(start + pasted.length))
        return true
    }

    if (event.key == Key.Tab) {
        val start = selection.min.coerceIn(0, source.length)
        val end = selection.max.coerceIn(start, source.length)
        applyEdit(start, end, "    ", TextRange(start + 4))
        return true
    }

    if (collapsed && event.key == Key.Backspace && caret == lineStart && lineNumber > 0) {
        val previousLineEnd = lineIndex.lineEnd(lineNumber - 1)
        applyEdit(previousLineEnd, lineStart, "", TextRange(previousLineEnd))
        return true
    }

    if (collapsed && event.key == Key.Delete && caret == lineEnd && lineNumber < lineIndex.lineCount - 1) {
        val nextLineStart = lineIndex.lineStart(lineNumber + 1)
        applyEdit(lineEnd, nextLineStart, "", TextRange(lineEnd))
        return true
    }

    if ((event.key == Key.DirectionUp || event.key == Key.DirectionDown) && collapsed) {
        val targetLine = if (event.key == Key.DirectionUp) lineNumber - 1 else lineNumber + 1
        if (targetLine !in 0 until lineIndex.lineCount) return true
        val targetStart = lineIndex.lineStart(targetLine)
        val targetEnd = lineIndex.lineEnd(targetLine)
        val targetCaret = targetStart + (caret - lineStart).coerceIn(0, targetEnd - targetStart)
        val nextSelection = if (event.isShiftPressed) {
            TextRange(selection.start, targetCaret)
        } else {
            TextRange(targetCaret)
        }
        onValueChange(value.copy(selection = nextSelection, composition = null))
        return true
    }

    if (collapsed && event.key == Key.DirectionLeft && caret == lineStart && lineNumber > 0) {
        val target = lineIndex.lineEnd(lineNumber - 1)
        val targetSelection = if (event.isShiftPressed) {
            TextRange(selection.start, target)
        } else {
            TextRange(target)
        }
        onValueChange(value.copy(selection = targetSelection, composition = null))
        return true
    }

    if (collapsed && event.key == Key.DirectionRight && caret == lineEnd &&
        lineNumber < lineIndex.lineCount - 1
    ) {
        val target = lineIndex.lineStart(lineNumber + 1)
        val targetSelection = if (event.isShiftPressed) {
            TextRange(selection.start, target)
        } else {
            TextRange(target)
        }
        onValueChange(value.copy(selection = targetSelection, composition = null))
        return true
    }

    if (!collapsed && (event.key == Key.DirectionUp || event.key == Key.DirectionDown) && event.isShiftPressed) {
        val targetLine = if (event.key == Key.DirectionUp) lineNumber - 1 else lineNumber + 1
        if (targetLine !in 0 until lineIndex.lineCount) return true
        val targetStart = lineIndex.lineStart(targetLine)
        val targetEnd = lineIndex.lineEnd(targetLine)
        val targetCaret = targetStart + (caret - lineStart).coerceIn(0, targetEnd - targetStart)
        onValueChange(value.copy(selection = TextRange(selection.start, targetCaret), composition = null))
        return true
    }

    return false
}
