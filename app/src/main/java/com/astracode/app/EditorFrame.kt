package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.astracode.buildengine.BuildDiagnostic
import com.astracode.ui.screens.Destination
import com.astracode.ui.screens.WorkspaceRail
import com.astracode.ui.theme.*

@Composable
internal fun EditorFrame(
    path: String, text: String, caret: Int, standalone: Boolean,
    shellLog: String, buildLog: String, diagnostics: List<BuildDiagnostic>,
    openIssue: (BuildDiagnostic) -> Unit, go: (Destination) -> Unit,
    jump: (Int) -> Unit, sourceTools: () -> Unit, explorer: @Composable () -> Unit, editor: @Composable () -> Unit,
) {
    var showTree by rememberSaveable { mutableStateOf(true) }
    var panel by rememberSaveable { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(true) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 680.dp && !standalone
        val room = maxHeight >= 460.dp
        val dockHeight = (maxHeight * .30f).coerceIn(132.dp,260.dp)
        val treeWidth = (maxWidth * .22f).coerceIn(170.dp,290.dp)
        Row(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (wide) WorkspaceRail(true) {
                if (it == Destination.TREE) showTree = !showTree
                else if (it == Destination.TERMINAL && room) { expanded = true; panel = 0; go(it) }
                else go(it)
            }
            Column(Modifier.weight(1f).fillMaxHeight(),verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (wide && showTree) Box(Modifier.width(treeWidth).fillMaxHeight()) { explorer() }
                    Row(Modifier.weight(1f).fillMaxHeight().glass(radius = 11)) {
                        Box(Modifier.weight(1f)) { editor() }
                        if (wide && text.length in 1..160_000) CodeMap(text,caret,jump)
                    }
                    if (wide && room) {
                        Column(Modifier.glass().padding(vertical = 3.dp)) {
                            IconButton({ go(Destination.CHAT) }) { Icon(Icons.Outlined.AutoAwesome,"AI Chat",tint = Lilac) }
                            IconButton({ go(Destination.AGENTS) }) { Icon(Icons.Outlined.Groups,"Agents") }
                            IconButton({ go(Destination.SKILLS) }) { Icon(Icons.Outlined.Layers,"Skills") }
                            IconButton({ go(Destination.PREVIEW) }) { Icon(Icons.Outlined.Visibility,"Preview") }
                        }
                    }
                }
                if (wide && room) {
                    Column(Modifier.fillMaxWidth().height(if (expanded) dockHeight else 42.dp).glass(radius = 11)) {
                        Row(Modifier.fillMaxWidth().height(42.dp),verticalAlignment = Alignment.CenterVertically) {
                            TextButton(sourceTools) { Text("Source") }
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("Terminal","Output","Problems (${diagnostics.size})").forEachIndexed { i,label ->
                                    Text(label,Modifier.then(if (i == panel) Modifier.glass(true,radius = 8) else Modifier)
                                        .clickable { panel = i; expanded = true }.padding(horizontal = 10.dp, vertical = 5.dp),
                                        style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            IconButton({ go(Destination.TERMINAL) }) { Icon(Icons.Outlined.Terminal,"Open terminal") }
                            IconButton({ expanded = !expanded }) {
                                Icon(if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,"Toggle panel")
                            }
                        }
                        if (expanded) when (panel) {
                            0 -> Box(Modifier.fillMaxSize().clickable { go(Destination.TERMINAL) }.padding(9.dp)) {
                                if (shellLog.isEmpty()) Text("$  Type a command…", color = Aurora)
                                else ConsoleText(shellLog,Modifier.fillMaxSize())
                            }
                            1 -> ConsoleText(buildLog.ifEmpty { "No build output" },Modifier.fillMaxSize().padding(9.dp))
                            else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 9.dp)) {
                                if (diagnostics.isEmpty()) Note("No build diagnostics")
                                diagnostics.forEach { issue ->
                                    TextButton({ openIssue(issue) }) { Text("${issue.path}:${issue.line}   ${issue.message}") }
                                }
                            }
                        }
                    }
                }
                if (wide && text.length <= 160_000) {
                    val at = caret.coerceIn(0,text.length)
                    val line = remember(text,at) { 1 + text.take(at).count { it == '\n' } }
                    val column = at - text.lastIndexOf('\n',at - 1)
                    Row(Modifier.fillMaxWidth().glass(radius = 8).padding(horizontal = 12.dp,vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Code,null,Modifier.size(16.dp),Lilac)
                        Spacer(Modifier.weight(1f))
                        Text("Ln $line, Col $column",fontSize = 11.sp)
                        Text(path.substringAfterLast('.',"Text").uppercase(),fontSize = 11.sp,color = Lilac)
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeMap(text: String, caret: Int, jump: (Int) -> Unit) {
    val lines = remember(text) { text.split('\n') }
    val current = remember(text,caret) { text.take(caret.coerceIn(0,text.length)).count { it == '\n' } }
    val action by rememberUpdatedState(jump)
    Canvas(Modifier.width(44.dp).fillMaxHeight().background(Iris.copy(.04f)).testTag("editor-map")
        .pointerInput(lines.size) {
            detectTapGestures { at ->
                val step = minOf(4.dp.toPx(),size.height.toFloat() / lines.size)
                action((at.y / step).toInt().coerceIn(0,lines.lastIndex) + 1)
            }
        }) {
        val step = minOf(4.dp.toPx(),size.height / lines.size)
        val stride = (1f / step).toInt().coerceAtLeast(1)
        for (i in lines.indices step stride) {
            val line = lines[i]
            val code = line.trimStart()
            if (code.isBlank()) continue
            val tint = when {
                code.startsWith("//") || code.startsWith("#") -> Mint
                '"' in code || '\'' in code -> Color(0xFFFFAB97)
                '(' in code -> Aurora
                else -> Lilac
            }
            val start = minOf(line.length - code.length,26) * size.width / 84f
            drawLine(tint.copy(.7f),Offset(start,i*step),
                Offset(minOf(size.width - 2,start + code.length * size.width / 84f),i*step),1.2f)
        }
        drawLine(Color.White,Offset(0f,current*step),Offset(size.width,current*step),2f)
    }
}
