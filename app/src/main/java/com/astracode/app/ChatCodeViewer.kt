package com.astracode.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.astracode.ui.theme.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class CodeRenderKey(
    val source:String,val language:String,val primary:Color,val secondary:Color,
    val error:Color,val normal:Color,val muted:Color,val highlight:Boolean,
)

@Composable
private fun renderedChatCode(source:String,language:String,completePage:Boolean):AnnotatedString {
    val colors=MaterialTheme.colorScheme
    val key=CodeRenderKey(source,language,colors.primary,colors.secondary,colors.error,colors.onSurface,colors.onSurfaceVariant,
        completePage&&colors.surfaceContainerLow.luminance()<.35f&&!LocalAstraExperience.current.customColors)
    val parsed by produceState<Pair<CodeRenderKey,AnnotatedString>?>(null,key){
        value=withContext(Dispatchers.Default){
            val result=if(isPatchFence(key.language))buildAnnotatedString{
                key.source.lineSequence().forEachIndexed{index,line->
                    if(index>0)append("\n")
                    val tone=when(patchLineKind(line)){
                        PatchLineKind.Header->key.muted
                        PatchLineKind.Hunk->key.primary
                        PatchLineKind.Added->key.secondary
                        PatchLineKind.Removed->key.error
                        PatchLineKind.Context->key.normal
                    }
                    withStyle(SpanStyle(color=tone)){append(line)}
                }
            }else buildAnnotatedString{
                append(key.source)
                if(key.highlight){
                    val extension=when(key.language.lowercase()){
                        "kotlin"->"kt";"python"->"py";"javascript"->"js";"typescript"->"ts";"shell","bash"->"sh"
                        else->key.language.lowercase()
                    }
                    if(key.source.length<=24_000)runCatching{findSyntaxHighlightSpans(key.source,"sample."+extension)}
                        .getOrDefault(emptyList()).forEach{span->addStyle(span.style,span.start,span.end)}
                }
            }
            key to result
        }
    }
    return parsed?.takeIf{it.first==key}?.second ?: remember(source){AnnotatedString(source)}
}

/**
 * Shared frame and heading for active and immutable code. A live fence uses the
 * same visual shell, but intentionally cannot expose copy/run/review actions for
 * an incomplete or clipped model response.
 */
@Composable
private fun ChatCodeFrame(full:Boolean=false,content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().then(if(full)Modifier.fillMaxHeight()else Modifier)
        .chatPane(14).testTag("chat-code-card"),
        verticalArrangement=Arrangement.spacedBy(5.dp),content=content)
}

@Composable
private fun ChatCodeHeading(language:String,diff:Boolean,subtitle:String?=null,
    actions:@Composable RowScope.()->Unit = {}){
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .padding(horizontal=9.dp,vertical=5.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
        Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.secondaryContainer,MaterialTheme.shapes.small),
            contentAlignment=Alignment.Center){
            Icon(if(diff)Icons.Outlined.Difference else Icons.Filled.Code,null,Modifier.size(19.dp),
                tint=MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Column(Modifier.weight(1f)){
            Text(if(diff)"Proposed patch"else language.ifBlank{"Code"},style=MaterialTheme.typography.labelLarge,
                maxLines=2,overflow=TextOverflow.Ellipsis)
            subtitle?.let{Text(it,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
        actions()
    }
}

@Composable
internal fun StreamingCodeMessageCard(language:String,code:AnnotatedString){
    // The live body is already bounded by TypedBody. Do not paginate, compute code
    // statistics or launch a syntax highlighter on each arriving provider chunk.
    val y=rememberScrollState()
    val x=rememberScrollState()
    var previousMax by remember{mutableIntStateOf(0)}
    LaunchedEffect(y.maxValue){
        val max=y.maxValue
        if(max!=Int.MAX_VALUE){
            if(y.value>=previousMax) y.scrollTo(max)
            previousMax=max
        }
    }
    ChatCodeFrame{
        ChatCodeHeading(language,false,"Streaming")
        Text(code,fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=17.sp,softWrap=false,
            color=MaterialTheme.colorScheme.onSurface,
            modifier=Modifier.fillMaxWidth().heightIn(max=300.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .verticalScroll(y).horizontalScroll(x).padding(10.dp).testTag("chat-live-code-page"))
    }
}

/**
 * Code stays immutable. A small phone renders only one bounded page; Copy and reviewed
 * command actions always use the exact complete fence, never a visible slice.
 */
@Composable
internal fun CodeMessageCard(language:String,code:String,review:((String)->Unit)?=null){
    val clipboard=LocalClipboardManager.current
    val diff=isPatchFence(language)
    val pages=remember(code){chatTextPages(code)}
    var expanded by remember(code,language){mutableStateOf(false)}
    var wrap by remember(code,language){mutableStateOf(false)}
    var page by remember(code,language){mutableIntStateOf(0)}
    val observed by produceState<Pair<Pair<String,Boolean>,ChatCodeStats>?>(null,code,diff){
        val request=code to diff
        value=withContext(Dispatchers.Default){request to chatCodeStats(code,diff)}
    }
    val stats=observed?.takeIf{it.first==(code to diff)}?.second

    @Composable fun panel(full:Boolean){
        val position=if(full)page.coerceIn(pages.indices)else 0
        val chunk=remember(code,pages[position]){chatPageText(code,pages[position])}
        val colored=renderedChatCode(chunk,language,pages.size==1)
        ChatCodeFrame(full){
            ChatCodeHeading(language,diff,stats?.let{"${it.lines} lines"}){
                IconButton({clipboard.setText(AnnotatedString(code))},Modifier.size(48.dp)){
                    Icon(Icons.Filled.ContentCopy,"Copy code",Modifier.size(19.dp))
                }
                IconButton({expanded=!full},Modifier.size(48.dp)){
                    Icon(if(full)Icons.Filled.Close else Icons.Outlined.OpenInFull,if(full)"Close code"else"Expand code",Modifier.size(19.dp))
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=9.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilterChip(wrap,{wrap=!wrap},{Text(if(wrap)"Wrapped lines"else"Wrap lines")},
                    leadingIcon={Icon(Icons.Outlined.WrapText,null,Modifier.size(17.dp))},
                    modifier=Modifier.heightIn(min=48.dp).testTag("chat-code-wrap"))
                if(diff&&stats!=null){
                    Text("+${stats.added}",color=MaterialTheme.colorScheme.secondary,style=MaterialTheme.typography.labelLarge)
                    Text("−${stats.removed}",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelLarge)
                }
                if(pages.size>1)Text("Page ${position+1}/${pages.size}",style=MaterialTheme.typography.labelMedium)
            }
            if(diff)Text("Preview only · not applied by this view; counts are line markers.",Modifier.padding(horizontal=10.dp),
                style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(review!=null&&!diff)TextButton({review(code)},Modifier.fillMaxWidth().heightIn(min=48.dp).padding(horizontal=8.dp).testTag(if(full)"chat-full-code-review"else"chat-code-review")){
                Icon(Icons.Outlined.Terminal,null,Modifier.size(19.dp));Spacer(Modifier.width(6.dp));Text("Review command")
            }
            if(full&&pages.size>1){
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    OutlinedButton({page--},enabled=position>0,modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("chat-code-prev")){
                        Text("Previous")
                    }
                    OutlinedButton({page++},enabled=position<pages.lastIndex,modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("chat-code-next")){
                        Text("Next")
                    }
                }
            }
            key(position,wrap,full){
                val y=rememberScrollState()
                val x=rememberScrollState()
                SelectionContainer(Modifier.fillMaxWidth().then(if(full)Modifier.weight(1f)else Modifier.heightIn(max=300.dp))){
                    Text(colored,fontFamily=FontFamily.Monospace,fontSize=if(full)14.sp else 12.sp,
                        lineHeight=if(full)21.sp else 17.sp,softWrap=wrap,color=MaterialTheme.colorScheme.onSurface,
                        modifier=Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest).verticalScroll(y)
                            .then(if(wrap)Modifier else Modifier.horizontalScroll(x)).padding(10.dp)
                            .testTag(if(full)"chat-full-code-page"else"chat-code-page"))
                }
            }
            if(!full&&pages.size>1)Text("Preview page · expand to read other pages or copy all code.",Modifier.padding(horizontal=10.dp,vertical=5.dp),
                style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    panel(false)
    if(expanded)Dialog({expanded=false},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().padding(10.dp)){
            panel(true)
        }
    }
}
