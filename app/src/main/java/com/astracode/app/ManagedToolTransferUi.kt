package com.astracode.app

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass
import kotlinx.coroutines.delay
import java.util.Locale

/** Local official project artwork for supported known marks, native generic tool symbols otherwise.
 * No network request, WebView or user-dependent icon download occurs during rendering.
 */
@Composable
internal fun ToolIcon(name:String,modifier:Modifier=Modifier){
    val words=name.lowercase(Locale.ROOT)
    val drawable=when{
        "python" in words||"build bridge" in words->R.drawable.tool_logo_python
        "android" in words||"aapt2" in words||"apksigner" in words||"adb"==words->R.drawable.tool_logo_android
        "nodejs" in words||"node.js" in words||words=="npm"||words=="node"->R.drawable.tool_logo_node
        words=="go"||"golang" in words||words=="go version"->R.drawable.tool_logo_go
        words=="git"||"git &" in words||words.startsWith("git and ")->R.drawable.tool_logo_git
        "rust" in words||words=="cargo"->R.drawable.tool_logo_rust
        "kotlin" in words||words=="kotlinc"->R.drawable.tool_logo_kotlin
        else->null
    }
    val glyph=when{
        "jdk" in words||"java" in words||"kotlin" in words||words=="c / c++"||"clang" in words->Icons.Outlined.Code
        "gradle" in words||"cmake" in words||words in setOf("make","ninja")->Icons.Outlined.Build
        "linux" in words||"proot" in words||words in setOf("bash","sh","curl","ssh","openssh")->Icons.Outlined.Terminal
        "editor" in words||"code-server" in words||"vscode" in words||"vs code" in words->Icons.Outlined.Extension
        "flutter" in words||"dart" in words->Icons.Outlined.Code
        else->Icons.Outlined.Archive
    }
    Box(modifier.size(38.dp).background(if(drawable!=null)Color(0xfff4f6f3) else MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(7.dp)),
        contentAlignment=Alignment.Center){
        if(drawable!=null) Image(painterResource(drawable),null,Modifier.size(29.dp))
        else Icon(glyph,null,Modifier.size(22.dp),tint=MaterialTheme.colorScheme.secondary)
    }
}

private fun elapsedLabel(millis:Long):String{
    val seconds=(millis/1000L).coerceAtLeast(0)
    val hours=seconds/3600
    return if(hours>0)String.format(Locale.ROOT,"%d:%02d:%02d",hours,(seconds/60)%60,seconds%60)
    else String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60)
}
private fun transferBytes(value:Long):String{
    val n=value.coerceAtLeast(0)
    return when{
        n>=1024L*1024L->String.format(Locale.ROOT,"%.1f MiB",n.toDouble()/(1024*1024))
        n>=1024L->String.format(Locale.ROOT,"%.1f KiB",n.toDouble()/1024)
        else->"$n B"
    }
}

@Composable
private fun ToolTransferMeter(progress:ToolTransferProgress?,active:Boolean,modifier:Modifier=Modifier){
    val animated=LocalAstraMotionAllowed.current
    val fraction=(progress?.percent?:0.0).div(100.0).coerceIn(0.0,1.0).toFloat()
    val display by animateFloatAsState(fraction,animationSpec=if(animated)tween(220) else snap(),label="actual-tool-progress")
    if(progress?.percent!=null){
        LinearProgressIndicator(progress={display},modifier=modifier.fillMaxWidth().testTag("tool-transfer-progress"))
    }else if(active&&animated){
        LinearProgressIndicator(modifier.fillMaxWidth().testTag("tool-transfer-indeterminate"))
    }else if(active){
        // Reduced motion: a stationary track, not a made-up percentage.
        Box(modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

@Composable
internal fun ToolTransferCard(state:ToolTransferState,progress:ToolTransferProgress?,elapsed:Long,
    onPause:()->Unit,onResume:()->Unit,onCancel:()->Unit,onInspect:(()->Unit)?=null){
    val scheme=MaterialTheme.colorScheme
    val phaseColor=when(state.phase) {
        ToolTransferPhase.FAILED -> scheme.error
        ToolTransferPhase.DOWNLOADING, ToolTransferPhase.INSTALLING -> scheme.primary
        ToolTransferPhase.INSPECTING -> scheme.secondary
        else -> scheme.onSurfaceVariant
    }
    Column(Modifier.fillMaxWidth().glass(radius=20).padding(12.dp).testTag("managed-tool-transfer"),
        verticalArrangement=Arrangement.spacedBy(10.dp)){
        // Keep the real tool identity separate from its phase and time.
        // A wide package name can wrap without squeezing the elapsed value.
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            ToolIcon(state.spec.label)
            Text(state.spec.label,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        }
        Surface(shape=MaterialTheme.shapes.medium,color=scheme.surfaceContainerLowest) {
            Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Text(state.phase.label,style=MaterialTheme.typography.labelLarge,color=phaseColor)
                Text("Elapsed "+elapsedLabel(elapsed),Modifier.testTag("tool-transfer-elapsed"),
                    style=MaterialTheme.typography.labelLarge,color=scheme.onSurfaceVariant)
                if(state.active)ToolTransferMeter(progress,state.active)
            }
        }
        if(state.active&&state.phase!=ToolTransferPhase.INSPECTING){
            val amount=progress?.percent
            Text(if(amount!=null)String.format(Locale.ROOT,"%.1f%% %s",amount,
                if(state.phase==ToolTransferPhase.INSTALLING)"installed (APT stage)" else "download progress")
                else "Percentage unavailable",Modifier.testTag("tool-transfer-percentage"),style=MaterialTheme.typography.bodySmall)
            if(progress?.currentBytes!=null){
                Text(transferBytes(progress.currentBytes)+(progress.totalBytes?.let{" / "+transferBytes(it)}?:" received · total unknown"),
                    style=MaterialTheme.typography.bodySmall)
            }
        }
        // Bind settled receipts to the exact tool in the visible text, so a
        // previous completed install is never mistaken for a later operation.
        if(state.message.isNotBlank())Note(if(state.active)state.message else state.spec.label+" · "+state.message)
        when(state.phase){
            ToolTransferPhase.DOWNLOADING->TransferActions(onPause,onCancel,false)
            ToolTransferPhase.PAUSED,ToolTransferPhase.FAILED->{
                if(state.resumeAllowed)TransferActions(onResume,onCancel,true)
                else if(state.phase==ToolTransferPhase.FAILED&&state.spec.sdk==null&&onInspect!=null){
                    if(state.recoveryRequired)Note("Inspect the previous native package state before starting another tool download or installation.")
                    OutlinedButton(onInspect,Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("inspect-tool-installation")){
                        Icon(Icons.Outlined.Info,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text("Inspect package state")
                    }
                }
            }
            ToolTransferPhase.INSTALLING->Note("Pause and cancel are unavailable during the package-manager transaction.")
            ToolTransferPhase.INSPECTING->Note("Local metadata inspection only. No package downloads or repairs.")
            else->Unit
        }
    }
}

/** Full-width controls stack on compact screens instead of truncating a
 * real pause, resume or cancel action when system text size is enlarged. */
@Composable
private fun TransferActions(primary:()->Unit,cancel:()->Unit,resume:Boolean){
    val font=androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val compact=maxWidth < (240*font).dp
        val primaryButton: @Composable (Modifier) -> Unit = { modifier ->
            val actionModifier=modifier.heightIn(min=48.dp)
                .testTag(if(resume)"resume-tool-transfer" else "pause-tool-transfer")
            if(resume) Button(primary,actionModifier){
                Icon(Icons.Outlined.PlayArrow,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text("Resume")
            } else OutlinedButton(primary,actionModifier){
                Icon(Icons.Outlined.Pause,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text("Pause")
            }
        }
        val cancelButton: @Composable (Modifier) -> Unit = { modifier ->
            TextButton(cancel,modifier.heightIn(min=48.dp).testTag("cancel-tool-transfer")){Text("Cancel")}
        }
        if(compact) Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
            primaryButton(Modifier.fillMaxWidth())
            cancelButton(Modifier.fillMaxWidth())
        } else Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            primaryButton(Modifier.weight(1f))
            cancelButton(Modifier.weight(1f))
        }
    }
}

@Composable
internal fun ManagedToolTransferPanel(){
    val context=LocalContext.current
    LaunchedEffect(context){ToolTransfers.initialize(context)}
    val current=ToolTransfers.state?:return
    var snapshot by remember(current.operationId,current.phase){mutableStateOf(ToolTransfers.progress.get())}
    var elapsed by remember(current.operationId,current.phase){mutableLongStateOf(current.elapsedNow)}
    LaunchedEffect(current.operationId,current.phase){
        var tick=0
        while(current.active){
            snapshot=ToolTransfers.progress.get()
            elapsed=current.elapsedNow
            if(tick++%40==0)ToolTransfers.checkpoint()
            delay(250)
        }
    }
    var resumeNotice by remember(current.operationId,current.phase){mutableStateOf("")}
    if(resumeNotice.isNotBlank())Note(resumeNotice)
    // Each visible button is bound to its actual transfer generation; a late tap
    // on an old card cannot pause/cancel/resume a newly accepted operation.
    val expected=current.operationId
    ToolTransferCard(current,snapshot,elapsed,{ToolTransfers.pause(expected)},{
        resumeNotice=if(ToolTransfers.resume(context,expected))"" else "Resume unavailable. Check AstraOffline and the current transfer."
    },{ToolTransfers.cancel(expected)},{
        resumeNotice=if(ToolTransfers.inspectInstallation(context,expected))"" else "Inspection unavailable for the current transfer."
    })
}

/** External terminal/service progress cannot be observed. Show elapsed and honest indeterminate activity. */
@Composable
internal fun OpaqueToolProgress(label:String,detail:String="The external tool does not expose download totals or safe pause/resume controls.",startedAt:Long=0){
    val start=remember(label,startedAt){startedAt.takeIf{it>0}?:SystemClock.elapsedRealtime()}
    var duration by remember(label){mutableLongStateOf(0)}
    LaunchedEffect(label){while(true){duration=SystemClock.elapsedRealtime()-start;delay(1000)}}
    Column(Modifier.fillMaxWidth().glass(radius=18).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            ToolIcon(label)
            Text(label,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        }
        Text("Elapsed "+elapsedLabel(duration),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.secondary)
        ToolTransferMeter(null,true)
        Note(detail)
    }
}

@Composable
internal fun ToolArtworkCredits(){
    val context=LocalContext.current
    var visible by remember{mutableStateOf(false)}
    TextButton({visible=true}){Text("Tool icon sources")}
    if(visible)AlertDialog(onDismissRequest={visible=false},title={Text("Tool icon sources")},
        text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Note("Project marks identify the corresponding installed tool; they do not imply endorsement. Marks without an available compatible official asset use local generic symbols.")
            Note("Python Software Foundation · unaltered logo device; Python trademark policy. Node.js project · official green JS icon. Go project · official blue wordmark. Git Logo by Jason Long · CC BY 3.0. Android robot reproduced or modified from work created and shared by Google and used according to terms described in Creative Commons 3.0 Attribution License.")
            TextButton({context.openBrowser("https://www.python.org/community/logos/")}){Text("Python logo")}
            TextButton({context.openBrowser("https://nodejs.org/en/about/branding/")}){Text("Node.js branding")}
            TextButton({context.openBrowser("https://go.dev/brand")}){Text("Go branding")}
            TextButton({context.openBrowser("https://git-scm.com/community/logos")}){Text("Git logo")}
            TextButton({context.openBrowser("https://developer.android.com/distribute/marketing-tools/brand-guidelines")}){Text("Android branding")}
            Note("Rust and the Rust logo are Rust Foundation marks. Artwork: Creative Commons Attribution; rasterized and resized from original official SVG.")
            TextButton({context.openBrowser("https://rust-lang.org/policies/media-guide/")}){Text("Rust project logo")}
            Note("Kotlin icon from the Kotlin Foundation's official assets, shown only to identify the Kotlin language alongside other languages.")
            TextButton({context.openBrowser("https://kotlinlang.org/docs/kotlin-brand-assets.html")}){Text("Kotlin brand assets")}
        }},confirmButton={TextButton({visible=false}){Text("Close")}})
}
