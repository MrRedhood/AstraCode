package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.astracode.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.commonmark.node.*
import org.commonmark.node.Text as MdText
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.*
import org.commonmark.parser.Parser

private val markdownParser by lazy {
    Parser.builder().extensions(listOf(TablesExtension.create(), StrikethroughExtension.create())).build()
}

private fun Node.children(): Sequence<Node> = generateSequence(firstChild) { it.next }

internal data class ResponseBlock(
    val text: AnnotatedString, val language: String? = null, val table: Boolean = false,
)

// Parsed spans inherit the current readable theme; no baked dark-palette colors in saved Markdown.
private val inlineCode = SpanStyle(fontFamily = FontFamily.Monospace)
private val accent = SpanStyle(fontWeight = FontWeight.SemiBold)

private fun AnnotatedString.Builder.render(node: Node, depth: Int = 0) {
    if (depth > 48) { append("…"); return }
    fun children() { for (child in node.children()) render(child,depth + 1) }
    when (node) {
        is MdText -> {
            val task = node.previous == null && node.parent?.parent is ListItem
            val text = node.literal
            when {
                task && text.startsWith("[x] ",true) -> {
                    withStyle(accent) { append("✓  ") }
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(text.drop(4)) }
                }
                task && text.startsWith("[ ] ") -> append("○  " + text.drop(4))
                else -> append(text)
            }
        }
        is Heading -> withStyle(SpanStyle(fontSize = (20 - node.level).coerceAtLeast(16).sp, fontWeight = FontWeight.Bold)) { children() }
        is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { children() }
        is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children() }
        is Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { children() }
        is Code -> withStyle(inlineCode) { append(node.literal) }
        is Link -> {
            val url = runCatching { java.net.URI(node.destination) }.getOrNull()
            val allowed = url?.scheme in listOf("https","http") && !url?.host.isNullOrEmpty() && url?.userInfo == null
            if (allowed) pushLink(LinkAnnotation.Url(node.destination))
            withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { children() }
            if (allowed) pop()
        }
        is Image -> { append("▧ "); children() }
        is SoftLineBreak, is HardLineBreak -> append("\n")
        is ThematicBreak -> append("─────────────")
        is BlockQuote -> {
            withStyle(accent) { append("▎ ") }
            withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children() }
        }
        is ListBlock -> {
            if (node.parent is ListItem) append("\n")
            val start = (node as? OrderedList)?.markerStartNumber ?: 1
            val indent = generateSequence(node.parent) { it.parent }.take(48).count { it is ListItem }
            node.children().forEachIndexed { index, item ->
                if (index != 0) append("\n")
                append("   ".repeat(indent))
                val first = (item.firstChild?.firstChild as? MdText)?.literal.orEmpty()
                if (!first.startsWith("[ ] ") && !first.startsWith("[x] ",true)) {
                    withStyle(accent) { append(if (node is OrderedList) "${start + index}.  " else "•  ") }
                }
                render(item,depth + 1)
            }
        }
        is FencedCodeBlock -> withStyle(inlineCode) { append(node.literal.trimEnd('\n')) }
        is IndentedCodeBlock -> withStyle(inlineCode) { append(node.literal.trimEnd('\n')) }
        is HtmlBlock -> append(node.literal)
        is HtmlInline -> append(node.literal)
        is TableRow -> { if (length > 0) append("\n"); children() }
        is TableCell -> { if (node.previous != null) append("   │   "); children() }
        is TableHead -> withStyle(accent) { children() }
        is org.commonmark.node.Paragraph -> { if (node.previous != null && length > 0) append("\n"); children() }
        else -> children()
    }
}

internal fun responseBlocks(content: String): List<ResponseBlock> {
    val root = markdownParser.parse(content)
    return root.children().map { block ->
        when (block) {
            is FencedCodeBlock -> ResponseBlock(AnnotatedString(block.literal.removeSuffix("\n")),
                block.info.substringBefore(' ').take(40).ifBlank { "code" })
            is IndentedCodeBlock -> ResponseBlock(AnnotatedString(block.literal.removeSuffix("\n")),"code")
            else -> ResponseBlock(buildAnnotatedString { render(block) },table = block is TableBlock)
        }
    }.toList()
}

internal fun parseChatMarkdown(content: String) = buildAnnotatedString {
    responseBlocks(content).forEachIndexed { index, part ->
        if (index > 0) append("\n\n")
        append(part.text)
    }
}

private const val IMMEDIATE_MARKDOWN_LIMIT = 4096
private data class ParsedMessageBody(val source: String,val blocks: List<ResponseBlock>)

private fun parseMessageBody(content: String): List<ResponseBlock> =
    runCatching { responseBlocks(content) }.getOrElse { listOf(ResponseBlock(AnnotatedString(content))) }

@Composable
internal fun MessageBody(content: String, review: ((String) -> Unit)? = null) {
    // Small stable messages do not need an empty composition followed by an asynchronous
    // structural insertion. Larger parses stay off the UI thread, but old parsed content
    // must never retain a clickable shell-review action when the source has changed.
    val blocks = if (content.length <= IMMEDIATE_MARKDOWN_LIMIT) {
        remember(content) { parseMessageBody(content) }
    } else {
        val parsed by produceState<ParsedMessageBody?>(null,content) {
            val source=content
            value = withContext(Dispatchers.Default) { ParsedMessageBody(source,parseMessageBody(source)) }
        }
        parsed?.takeIf { it.source==content }?.blocks.orEmpty()
    }
    if(blocks.isEmpty()&&content.isNotBlank()){
        Text("Formatting reply…",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }else CompletedReplyBlocks(blocks,review)
}

private const val REPLY_BLOCK_BATCH=12

/** Stable completed replies have bounded first composition. Every block remains accessible on demand. */
@Composable
internal fun CompletedReplyBlocks(blocks:List<ResponseBlock>,review:((String)->Unit)?=null,startLatest:Boolean=false) {
    val totalPages=((blocks.size+REPLY_BLOCK_BATCH-1)/REPLY_BLOCK_BATCH).coerceAtLeast(1)
    var page by remember(blocks,startLatest){mutableIntStateOf(if(startLatest)totalPages-1 else 0)}
    val first=page*REPLY_BLOCK_BATCH
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        blocks.subList(first,minOf(blocks.size,first+REPLY_BLOCK_BATCH)).forEachIndexed{index,block->
            key(first+index,block.language,block.table){
                val language=block.language
                if(language!=null){
                    val shell=language.lowercase() in setOf("sh","shell","bash","zsh")
                    CodeMessageCard(language,block.text.text,if(shell)review else null)
                }else ReplyTextBlock(block.text,block.table,startLatest&&first+index==blocks.lastIndex)
            }
        }
        if(totalPages>1)Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(5.dp)){
            TextButton({page--},enabled=page>0,modifier=Modifier.heightIn(min=48.dp).testTag("chat-earlier-reply-blocks")){Text("Earlier")}
            Text("Reply section ${page+1}/$totalPages",style=MaterialTheme.typography.labelSmall)
            TextButton({page++},enabled=page<totalPages-1,modifier=Modifier.heightIn(min=48.dp).testTag("chat-more-reply-blocks")){Text("Next section")}
        }
    }
}

/** Identical table enclosure for live and completed Markdown. */
internal fun Modifier.chatTablePane():Modifier = glass(radius=12).testTag("chat-table-card")

@Composable
private fun ReplyTextBlock(text:AnnotatedString,table:Boolean,startLatest:Boolean){
    val pages=remember(text){chatTextPages(text.text,8_000)}
    var page by remember(text,startLatest){mutableIntStateOf(if(startLatest)pages.lastIndex else 0)}
    val range=pages[page.coerceIn(pages.indices)]
    val visible=remember(text,range){text.subSequence(range.first,range.last+1)}
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
        SelectionContainer {
            Text(visible,modifier=if(table)Modifier.fillMaxWidth().chatTablePane().horizontalScroll(rememberScrollState()).padding(10.dp)
                else Modifier.fillMaxWidth(),
                color=MaterialTheme.colorScheme.onSurface,
                style=MaterialTheme.typography.bodyMedium.copy(fontSize=14.sp,lineHeight=19.sp))
        }
        if(pages.size>1){
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                TextButton({page--},enabled=page>0,modifier=Modifier.heightIn(min=48.dp)){Text("Previous")}
                Text("Part ${page+1}/${pages.size}",style=MaterialTheme.typography.labelSmall)
                TextButton({page++},enabled=page<pages.lastIndex,modifier=Modifier.heightIn(min=48.dp)){Text("Next")}
            }
        }
    }
}
