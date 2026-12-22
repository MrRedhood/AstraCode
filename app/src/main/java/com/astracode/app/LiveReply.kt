package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.BreakIterator
import java.util.Locale

/** Close the incomplete inline span only for the preview. Preserve the provider's original text. */
internal fun previewMarkdown(input: String): String {
    val source = ChatProtocol.visible(input,streaming = true)
    if (source.isBlank()) return ""
    val line = source.substringAfterLast('\n')
    val before = source.dropLast(line.length)
    val fences = Regex("(?m)^ {0,3}(```|~~~)").findAll(before).count()
    if (fences % 2 != 0) {
        return if (line.trim() in setOf("`","``","~","~~")) before else source
    }
    if (line.trim() in setOf("`","``","~","~~","*","**","***","-","_","__",">") ||
        line.trim().matches(Regex("#{1,6}"))) return before
    if (line.trimStart().startsWith("```") || line.trimStart().startsWith("~~~")) return before
    val stack = ArrayDeque<String>()
    var index = 0
    var cut = line.length
    while (index < line.length) {
        val ch = line[index]
        if (ch == '\\') { index += 2; continue }
        if (ch !in "*_`~" || (stack.lastOrNull()?.startsWith("`") == true && ch != '`')) { index++; continue }
        var end = index + 1
        while (end < line.length && line[end] == ch) end++
        val marker = line.substring(index,end)
        val prev = line.getOrNull(index-1)
        val next = line.getOrNull(end)
        if (marker == stack.lastOrNull()) stack.removeLast()
        else if (next == null) { cut = index; break }
        else if (!next.isWhitespace() && (ch == '`' || prev?.isLetterOrDigit() != true) &&
            (ch != '~' || marker == "~~")) stack.addLast(marker)
        index = end
    }
    val visible = line.take(cut).trimEnd()
    return before + visible + stack.reversed().joinToString("")
}

internal class ReplyTyping {
    var raw by mutableStateOf("")
    var finalId by mutableStateOf<Long?>(null)
    var finalParsed by mutableStateOf(false)
    var blocks by mutableStateOf(emptyList<ResponseBlock>())
    var shown by mutableIntStateOf(0)
    fun reset() { raw = ""; finalId = null; finalParsed = false; blocks = emptyList(); shown = 0 }
}

// Scale with frame time, but never dump the backlog after a missed frame or resume.
internal fun replyFrameBudget(pending: Int, elapsedNanos: Long): Int {
    val perSecond = 600 + pending.coerceIn(0, 420) * 2
    val elapsed = elapsedNanos.coerceIn(0L, 33_333_333L)
    return ((elapsed * perSecond + 500_000_000L) / 1_000_000_000L).toInt().coerceIn(1, 32)
}

internal fun advanceReply(chars: BreakIterator, start: Int, count: Int): Int {
    var end = chars.following(start)
    if (end == BreakIterator.DONE) return start
    repeat(count - 1) {
        val next = chars.next()
        if (next == BreakIterator.DONE) return end
        end = next
    }
    return end
}

@Composable
internal fun AnimateReply(typing: ReplyTyping) {
    LaunchedEffect(typing) {
        snapshotFlow { typing.raw to typing.finalId }.collect { (raw, id) ->
            if (raw.isBlank()) return@collect
            val parsed = withContext(Dispatchers.Default) {
                runCatching { responseBlocks(if (id == null) previewMarkdown(raw) else raw) }.getOrNull()
            }
            if (typing.finalId == id && typing.raw.startsWith(raw) && parsed != null) {
                typing.blocks = parsed
                typing.finalParsed = id != null
            }
        }
    }
    LaunchedEffect(typing) {
        val chars = BreakIterator.getCharacterInstance(Locale.ROOT)
        snapshotFlow { typing.blocks to typing.finalParsed }.collect {
            var previousFrame = 0L
            var rendered: List<ResponseBlock>? = null
            var length = 0
            while (typing.blocks.isNotEmpty()) {
                val frame = withFrameNanos { it }
                // Use the newest formatted text even when more tokens arrived during the wait.
                val blocks = typing.blocks
                if (blocks.isEmpty()) break
                if (rendered !== blocks) {
                    val text = blocks.joinToString("") { it.text.text }
                    chars.setText(text)
                    length = text.length
                    rendered = blocks
                }
                val elapsed = if (previousFrame == 0L) 16_666_667L else frame - previousFrame
                previousFrame = frame
                val pending = length - typing.shown
                if (pending > 0) {
                    typing.shown = advanceReply(chars, typing.shown, replyFrameBudget(pending, elapsed))
                }
                if (typing.shown >= length) break
            }
            if (typing.finalParsed && typing.shown >= length) typing.reset()
        }
    }
}

@Composable
internal fun TypedBody(typing: ReplyTyping, review: ((String) -> Unit)? = null) {
    var remaining = typing.shown
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (block in typing.blocks) {
            if (remaining <= 0) break
            val take = minOf(remaining,block.text.length)
            val visible = block.text.subSequence(0,take)
            if (block.language != null && isPatchFence(block.language)) {
                StreamingPatchCard(visible.text, streaming = typing.finalId == null)
            } else if (block.language != null) CodeMessageCard(block.language,visible.text,
                if (take == block.text.length && block.language.lowercase() in setOf("sh","bash","shell","zsh")) review else null)
            else Text(visible,style = MaterialTheme.typography.bodyMedium)
            remaining -= take
        }
        if (typing.finalId != null) TextButton({ typing.reset() }) { Text("Show full reply") }
    }
}
