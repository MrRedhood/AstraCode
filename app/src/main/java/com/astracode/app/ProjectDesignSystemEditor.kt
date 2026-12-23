package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun ProjectDesignSystemEditor(run:DevelopmentRun,owner:CoroutineScope) {
    var open by rememberSaveable(run.workspace) { mutableStateOf(false) }
    val defaults=remember { ProjectThemePalette() }
    var primary by rememberSaveable(run.workspace) { mutableStateOf(defaults.primary) }
    var onPrimary by rememberSaveable(run.workspace) { mutableStateOf(defaults.onPrimary) }
    var bg by rememberSaveable(run.workspace) { mutableStateOf(defaults.background) }
    var onBg by rememberSaveable(run.workspace) { mutableStateOf(defaults.onBackground) }
    var radius by rememberSaveable(run.workspace) { mutableStateOf(defaults.corner) }
    var spacing by rememberSaveable(run.workspace) { mutableStateOf(defaults.padding) }
    var body by rememberSaveable(run.workspace) { mutableStateOf(defaults.body) }
    var heading by rememberSaveable(run.workspace) { mutableStateOf(defaults.heading) }
    var web by rememberSaveable(run.workspace) { mutableStateOf(false) }
    var module by rememberSaveable(run.workspace) { mutableStateOf("app") }
    var pkg by rememberSaveable(run.workspace) { mutableStateOf("") }
    var status by rememberSaveable(run.workspace) { mutableStateOf("") }
    ActionRow("Project design system","Reusable colors, typography, spacing and components",{open=!open})
    if(!open)return
    val idle=run.loaded && !run.active && !run.pending
    @Composable fun field(value:String,label:String,change:(String)->Unit) {
        OutlinedTextField(value,{change(it.take(7))},label={Text(label)},singleLine=true,enabled=idle)
    }
    @Composable fun number(label:String,n:Int,r:IntRange,change:(Int)->Unit) {
        Text("$label: $n")
        Slider(n.toFloat(),{change(it.roundToInt())},valueRange=r.first.toFloat()..r.last.toFloat(),enabled=idle)
    }
    field(primary,"Primary (#RRGGBB)"){primary=it}
    field(onPrimary,"Primary text (#RRGGBB)"){onPrimary=it}
    field(bg,"Background (#RRGGBB)"){bg=it}
    field(onBg,"Surface text (#RRGGBB)"){onBg=it}
    number("Corner dp / px",radius,0..32){radius=it}
    number("Spacing dp / px",spacing,4..32){spacing=it}
    number("Body sp / base px",body,12..22){body=it;heading=maxOf(heading,body)}
    number("Heading sp / base px",heading,maxOf(body,20)..40){heading=it}
    val p=runCatching { ProjectThemePalette(primary,onPrimary,bg,onBg,radius,spacing,body,heading) }.getOrNull()
    if(p==null)Note("Use four six-digit hexadecimal colors.")
    p?.let { palette ->
        fun color(hex:String)=Color(0xFF000000L or hex.substring(1).toLong(16))
        Surface(Modifier.fillMaxWidth(),color=color(palette.background),shape=RoundedCornerShape(radius.dp)) {
            Column(Modifier.padding(spacing.dp),verticalArrangement=Arrangement.spacedBy(spacing.dp)) {
                Text("Design preview",color=color(palette.onBackground),fontSize=heading.sp,fontWeight=FontWeight.SemiBold)
                Text("Readable body text and spacing.",color=color(palette.onBackground),fontSize=body.sp)
                Button({},colors=ButtonDefaults.buttonColors(containerColor=color(palette.primary),contentColor=color(palette.onPrimary)),
                    shape=RoundedCornerShape(radius.dp),contentPadding=PaddingValues(spacing.dp)) { Text("Sample action",fontSize=body.sp) }
            }
        }
        val ratios=palette.contrastRatios()
        Note("Primary text contrast "+String.format(Locale.ROOT,"%.2f",ratios[0])+":1 · surface text "+String.format(Locale.ROOT,"%.2f",ratios[1])+":1")
        if(!palette.acceptable())Note("Both text pairs must reach at least 4.5:1 before export. This checks text contrast only, not overall accessibility.")
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FilterChip(!web,{web=false},{Text("Android Compose")})
        FilterChip(web,{web=true},{Text("Web CSS")})
    }
    if(!web) {
        OutlinedTextField(module,{module=it.take(60)},label={Text("Module")},enabled=idle,singleLine=true)
        OutlinedTextField(pkg,{pkg=it.take(120)},label={Text("Kotlin package")},enabled=idle,singleLine=true)
        Note("Requires the selected project module to already use Jetpack Compose Material 3. Wrap your UI in AstraProjectTheme and use the generated button/heading components.")
    } else Note("Import the generated stylesheet, then use astra-surface, astra-heading and astra-button classes.")
    val output=runCatching {
        val valid=requireNotNull(p)
        if(web)"astra-design-system.css" to valid.webDesignSystem()
        else {
            require(module.matches(Regex("[A-Za-z0-9_-]{1,60}")))
            "$module/src/main/java/"+pkg.replace('.','/')+"/AstraDesignSystem.kt" to valid.composeDesignSystem(pkg)
        }
    }.getOrNull()
    if(output!=null)SelectionContainer {
        Text(output.second,Modifier.heightIn(max=220.dp).verticalScroll(rememberScrollState()),style=MaterialTheme.typography.bodySmall)
    }
    Button({
        val (path,code)=requireNotNull(output)
        run.launch(owner,"Generate project design system") {
            val before=withContext(Dispatchers.IO) { projectText(storage,path) }
            require(before==null || before==code) { "A design system already exists. Export never overwrites it." }
            if(before==null) {
                check(gate.review("Create reusable design system?",path+"\n\n"+code,"Create file"))
                checkpoint()
                applyBatch(listOf(Revision(path,null,code)),false)
            }
            status="Saved $path. Reference it in your app and build to verify."
        }
    },enabled=idle && output!=null) { Text("Generate design system file") }
    Note(status)
}
