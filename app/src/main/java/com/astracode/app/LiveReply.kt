package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.ChatMedia
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Close the incomplete inline span only for the preview. Preserve the provider's original text. */
internal fun previewMarkdown(input: String,allowPublicApproach:Boolean=false): String {
    val projected=if(allowPublicApproach)ChatApproachProtocol.livePreview(input)else input
    val source = ChatProtocol.visible(projected,streaming = true)
    if (source.isBlank()) return ""
    val line = source.substringAfterLast('\n')
    val before = source.dropLast(line.length)
    // The last line is still streaming. Only a complete compatible close
    // ends the surrounding code block; nested shorter/mixed fences are source.
    val open = liveFenceBefore(source, before.length)
    if (open != null) {
        val indent = line.takeWhile { it == ' ' }.length
        val marker = line.drop(indent).trimEnd(' ','\t','\r')
        val possibleClose = indent <= 3 && marker.isNotEmpty() && marker.length < open.marker.length &&
            marker.all { it == open.marker.first() }
        return if (possibleClose) before else source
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

/** Explicit request transport boundary; production uses WorkspaceAiAssistant, tests can
 * deliver delayed wire events without credentials, external services or fabricated completions. */
internal interface ChatReplySource {
    fun configured(provider: AiProvider): Boolean
    fun send(provider:AiProvider, model:String, baseUrl:String, history:String, prompt:String,
        media:List<ChatMedia>, cacheScope:String?, literalOnly:Boolean, onEvent:(AiStreamEvent)->Unit):String
}

/** The real incoming text is delivered promptly; batch subsequent bursty events into at
 * most one UI snapshot every 50 ms. Tool/usage/status events are forwarded unchanged.
 * The first and final snapshots are immediate; a slow lone delta is never stranded. */
internal suspend fun collectChatReply(
    events:ReceiveChannel<ChatStreamArrival>, onText:(String)->Unit, onEvent:(ChatStreamArrival)->Unit,
)=coroutineScope {
    val received=StringBuilder()
    var lastPublished=0
    var pending:Job?=null
    var count=0
    fun publish(){
        if(received.length!=lastPublished){
            lastPublished=received.length
            onText(received.toString())
        }
    }
    for(arrival in events){
        onEvent(arrival)
        val event=arrival.event
        if(event is AiStreamEvent.TextDelta && event.text.isNotEmpty()){
            received.append(event.text)
            if(lastPublished==0)publish()
            if(pending==null || pending?.isCompleted==true){
                pending=launch{delay(50);publish()}
            }
        }
        // Don't monopolize Main if the provider sends many tiny events in a burst.
        if(++count%32==0)yield()
    }
    pending?.cancel()
    publish()
}

internal class ReplyTyping {
    var raw by mutableStateOf("")
    var finalId by mutableStateOf<Long?>(null)
    var finalParsed by mutableStateOf(false)
    var blocks by mutableStateOf(emptyList<ResponseBlock>())
    var shown by mutableIntStateOf(0)
    var generation by mutableIntStateOf(0)
        private set
    var limited by mutableStateOf(false)
    var allowPublicApproach by mutableStateOf(false)
    fun reset() { generation++;raw = ""; finalId = null; finalParsed = false; blocks = emptyList(); shown = 0; limited=false;allowPublicApproach=false }
}

private data class ReplySnapshot(val raw:String,val id:Long?,val generation:Int,val allowPublicApproach:Boolean)
private const val LIVE_PREVIEW_LIMIT=48_000
private val LIVE_FENCE_LINE=Regex("(?m)^ {0,3}(`{3,}|~{3,})([^\\n\\r]*)$")
private data class LiveFence(val marker:String,val info:String)

/** CommonMark-compatible fence identity for the complete lines before a
 * preview boundary. A shorter fence or a different marker inside code cannot
 * close the surrounding box. Keep the live and bounded-tail parsers aligned. */
private fun liveFenceBefore(source:String,boundary:Int):LiveFence? {
    var open:LiveFence?=null
    for(match in LIVE_FENCE_LINE.findAll(source)){
        if(match.range.first>=boundary||match.range.last>=boundary)break
        val marker=match.groupValues[1]
        val info=match.groupValues[2]
        val current=open
        if(current==null){
            if(marker.first()!='`'||'`' !in info)open=LiveFence(marker,info.trim().take(40))
        }else if(marker.first()==current.marker.first()&&marker.length>=current.marker.length&&info.isBlank()){
            open=null
        }
    }
    return open
}

/**
 * Keep the live window bounded while retaining the surrounding code-fence
 * type. Without this, a long code reply reverts to plain, unboxed text until
 * the final response is parsed. The synthetic opening marker is parsed away;
 * it is never persisted or passed to command tools.
 */
internal fun boundedLiveReplyBlocks(source:String,limit:Int=LIVE_PREVIEW_LIMIT):List<ResponseBlock>{
    require(limit>0)
    if(source.length<=limit)return responseBlocks(source)
    var start=source.length-limit
    if(source[start].isLowSurrogate()&&source[start-1].isHighSurrogate())start++
    val open=liveFenceBefore(source,start)
    val tail=source.substring(start)
    val bounded=open?.let{it.marker+it.info+"\n"+tail}?:tail
    return responseBlocks(bounded)
}

@Composable
internal fun AnimateReply(typing: ReplyTyping) {
    LaunchedEffect(typing) {
        // A single background parser at a time, with snapshotFlow conflating arrivals.
        // No per-character or per-frame full-response reconstruction on the UI thread.
        snapshotFlow { ReplySnapshot(typing.raw,typing.finalId,typing.generation,typing.allowPublicApproach) }.collect { snapshot ->
            if(snapshot.raw.isBlank())return@collect
            val (parsed,limited)=withContext(Dispatchers.Default){
                val source=if(snapshot.id==null)previewMarkdown(snapshot.raw,snapshot.allowPublicApproach) else ChatProtocol.visible(snapshot.raw,false)
                val limit=snapshot.id==null && source.length>LIVE_PREVIEW_LIMIT
                val blocks=if(limit){
                    // Keep the active rendering bounded, but don't lose text or allow raw
                    // tool framing to leak. The complete final reply is stored separately.
                    runCatching{boundedLiveReplyBlocks(source)}.getOrElse{
                        val tail=source.takeLast(LIVE_PREVIEW_LIMIT).let{if(it.firstOrNull()?.isLowSurrogate()==true)it.drop(1) else it}
                        tail.chunked(2048).map { ResponseBlock(AnnotatedString(it)) }
                    }
                }else runCatching{responseBlocks(source)}.getOrElse{listOf(ResponseBlock(AnnotatedString(source)))}
                blocks to limit
            }
            if(typing.generation==snapshot.generation && typing.finalId==snapshot.id && typing.raw.startsWith(snapshot.raw)){
                typing.blocks=parsed
                typing.shown=parsed.sumOf{it.text.length}
                typing.limited=limited
                typing.finalParsed=snapshot.id!=null
            }
        }
    }
}

@Composable
internal fun TypedBody(typing: ReplyTyping, review: ((String) -> Unit)? = null) {
    val live=typing.finalId==null || !typing.finalParsed
    if(!live){
        CompletedReplyBlocks(typing.blocks,review,startLatest=true)
        return
    }
    // During a large/fragmented response only a bounded recent visual window is composed.
    // Provider output, tool interpretation and persisted completed reply remain untouched.
    val recent=typing.blocks.takeLast(48)
    val clipped=typing.limited||recent.size<typing.blocks.size||recent.any{it.text.length>12_000}
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        if(clipped)Text("Live preview · earlier text is included in the completed reply.",
            style=MaterialTheme.typography.labelSmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
        recent.forEachIndexed { index,block ->
            if(block.text.isNotEmpty()){
                var start=(block.text.length-12_000).coerceAtLeast(0)
                val raw=block.text.text
                if(start>0&&raw[start].isLowSurrogate()&&raw[start-1].isHighSurrogate())start++
                val visible=block.text.subSequence(start,block.text.length)
                key(index,block.language,block.table){
                    when{
                        block.language!=null && isPatchFence(block.language) -> StreamingPatchCard(visible.text,streaming=true)
                        block.language!=null -> StreamingCodeMessageCard(block.language,visible)
                        block.table -> Text(visible,modifier=Modifier.fillMaxWidth().chatTablePane()
                            .horizontalScroll(rememberScrollState()).padding(10.dp),
                            color=MaterialTheme.colorScheme.onSurface,
                            style=MaterialTheme.typography.bodyMedium.copy(fontSize=14.sp,lineHeight=19.sp))
                        else -> Text(visible,modifier=Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.onSurface,
                            style=MaterialTheme.typography.bodyMedium.copy(fontSize=14.sp,lineHeight=19.sp))
                    }
                }
            }
        }
    }
}
