package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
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
    jump: (Int) -> Unit, sourceTools: () -> Unit, compactMinimap: Boolean = false,
    miniMascot: EditorMascotState? = null,
    localSyntaxChecks: Boolean = false,
    comparisonTabs: List<EditorTab> = emptyList(),
    comparisonWorkspace: String = "",
    selectPrimary: (String) -> Unit = {},
    editSecondary: ((String, String) -> Boolean)? = null,
    saveSecondary: ((String) -> Unit)? = null,
    secondaryReadOnly: Boolean = false,
    suppressMinimap: Boolean = false,
    explorer: @Composable () -> Unit, editor: @Composable () -> Unit,
) {
    val layoutContext=androidx.compose.ui.platform.LocalContext.current.applicationContext
    var layout by remember(comparisonWorkspace){mutableStateOf(EditorWorkspaceLayouts.load(layoutContext,comparisonWorkspace))}
    var layoutDialog by remember(comparisonWorkspace){mutableStateOf(false)}
    var layoutMessage by remember(comparisonWorkspace){mutableStateOf("")}
    var showTree by rememberSaveable(comparisonWorkspace) { mutableStateOf(layout.tree) }
    var panel by rememberSaveable(comparisonWorkspace) { mutableIntStateOf(layout.activeDock) }
    var expanded by rememberSaveable(comparisonWorkspace) { mutableStateOf(layout.dockExpanded) }
    if(layoutDialog)EditorWorkspaceLayoutDialog(layout.copy(tree=showTree,dockExpanded=expanded,activeDock=panel),
        {layoutDialog=false}){draft->
        layoutMessage=runCatching{
            EditorWorkspaceLayouts.save(layoutContext,comparisonWorkspace,draft)
            layout=draft;showTree=draft.tree;expanded=draft.dockExpanded;panel=draft.activeDock;layoutDialog=false;""
        }.getOrElse{it.message?:"Could not save workspace layout"}
    }
    var referencePath by remember(comparisonWorkspace) { mutableStateOf<String?>(null) }
    var editorBounds by remember(path){mutableStateOf<Rect?>(null)}
    var lastEditorTouch by remember(path){mutableStateOf<Offset?>(null)}
    val currentBounds by rememberUpdatedState(editorBounds)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 680.dp && !standalone
        val room = maxHeight >= 460.dp
        val canSplit = !standalone && maxWidth >= 900.dp
        val referenceWidth = (maxWidth * .30f).coerceIn(240.dp, 410.dp)
        val referenceOptions = if (canSplit) splitEditorTabs(comparisonTabs, path) else emptyList()
        val reference = referenceOptions.firstOrNull { it.path == referencePath }
        val showMinimap = !suppressMinimap && reference == null && (wide || (compactMinimap && maxWidth >= 320.dp))
        val dockHeight = (maxHeight * (layout.dockPercent/100f)).coerceIn(132.dp,360.dp)
        val treeWidth = (maxWidth * (layout.treePercent/100f)).coerceIn(140.dp,360.dp)
        Row(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (wide) WorkspaceRail(true) {
                if (it == Destination.TREE) showTree = !showTree
                else if (it == Destination.TERMINAL && room) { expanded = true; panel = 0; go(it) }
                else go(it)
            }
            Column(Modifier.weight(1f).fillMaxHeight(),verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if(wide && !standalone && comparisonWorkspace.isNotBlank()) {
                    Row(verticalAlignment=Alignment.CenterVertically){
                        TextButton({layoutDialog=true},Modifier.testTag("editor-layout-button")){Text("Workspace layout")}
                        if(layoutMessage.isNotBlank())Text(layoutMessage)
                    }
                }
                if (canSplit && reference == null && referenceOptions.isNotEmpty()) {
                    SplitEditorPicker(referenceOptions) { referencePath = it }
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (wide && showTree && !layout.treeRight) Box(Modifier.width(treeWidth).fillMaxHeight()) { explorer() }
                    Row(Modifier.weight(1f).fillMaxHeight().glass(radius = 11)) {
                        Box(Modifier.weight(1f).onGloballyPositioned { coords ->
    val next=coords.boundsInRoot()
    if(editorBounds!=next){editorBounds=next;lastEditorTouch=null}
}.pointerInput(path) {
    awaitPointerEventScope{
        while(true){
            val event=awaitPointerEvent(PointerEventPass.Initial)
            val touch=event.changes.firstOrNull{it.pressed}
            val bounds=currentBounds
            if(touch!=null&&bounds!=null){
                val p=bounds.topLeft+touch.position
                if(bounds.contains(p))lastEditorTouch=p
            }
        }
    }
}){editor()}
                        if (showMinimap && text.length in 1..160_000) CodeMap(text,caret,jump)
                    }
                    if (wide && showTree && layout.treeRight) Box(Modifier.width(treeWidth).fillMaxHeight()) { explorer() }
                    if (reference != null) {
                        key(reference.path) {
                            SplitEditorReference(
                                reference,
                                edit = {
                                    val old = path
                                    selectPrimary(reference.path)
                                    referencePath = old
                                },
                                close = { referencePath = null },
                                onTextChange = editSecondary?.takeUnless { secondaryReadOnly }?.let { update -> { text: String -> update(reference.path,text) } },
                                save = saveSecondary?.takeUnless { secondaryReadOnly }?.let { save -> { save(reference.path) } },
                                modifier = Modifier.width(referenceWidth).fillMaxHeight(),
                            )
                        }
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
                if (localSyntaxChecks) LocalEditorIssueSummary(path,text,jump)
                if (miniMascot != null && (!wide || text.length > 160_000)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.End) {
                        EditorMiniAstraBot(miniMascot,gazeTargetInRoot=lastEditorTouch ?: editorBounds?.center) { go(Destination.CHAT) }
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
                        if (miniMascot != null) EditorMiniAstraBot(miniMascot,gazeTargetInRoot=lastEditorTouch ?: editorBounds?.center) { go(Destination.CHAT) }
                    }
                }
            }
        }
    }
}

internal fun minimapLineAt(y: Float, height: Float, lines: Int): Int {
    if (lines <= 1 || !y.isFinite() || !height.isFinite() || height <= 0f) return 1
    return ((y / height).coerceIn(0f, 1f) * lines).toInt().coerceIn(0, lines - 1) + 1
}

@Composable
internal fun CodeMap(text: String, caret: Int, jump: (Int) -> Unit) {
    val lines = remember(text) { text.split('\n') }
    val current = remember(text,caret) { text.take(caret.coerceIn(0,text.length)).count { it == '\n' } }
    var preview by remember(text) { mutableStateOf<Int?>(null) }
    var hover by remember(text) { mutableStateOf<Int?>(null) }
    val hoverAction=remember(text){ {line:Int?->hover=line} }
    val nativePointer=LocalAstraExperience.current.nativePointer
    val action by rememberUpdatedState(jump)
    Canvas(Modifier.width(48.dp).fillMaxHeight().background(Iris.copy(.04f)).testTag("editor-map")
        .semantics {
            contentDescription = "Code minimap"
            stateDescription = "Line ${current + 1} of ${lines.size}"
            if (lines.size > 1) {
                progressBarRangeInfo = ProgressBarRangeInfo((current + 1).toFloat(), 1f..lines.size.toFloat(),
                    (lines.size - 2).coerceAtMost(10_000))
                setProgress { position ->
                    if (!position.isFinite()) false else {
                        action(kotlin.math.round(position).toInt().coerceIn(1, lines.size))
                        true
                    }
                }
            }
        }
        .astraMinimapHover(nativePointer,lines.size,hoverAction)
        .pointerInput(lines.size) {
            detectTapGestures { at -> action(minimapLineAt(at.y, size.height.toFloat(), lines.size)) }
        }
        .pointerInput(lines.size) {
            detectDragGestures(
                onDragStart = { at -> preview = minimapLineAt(at.y, size.height.toFloat(), lines.size) },
                onDragEnd = { val selected = preview; preview = null; selected?.let(action) },
                onDragCancel = { preview = null },
            ) { change, _ ->
                change.consume()
                preview = minimapLineAt(change.position.y, size.height.toFloat(), lines.size)
            }
        }) {
        if (size.height <= 0f) return@Canvas
        val step = size.height / lines.size
        val stride = kotlin.math.ceil(1f / step).toInt().coerceAtLeast(1)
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
            val y = (i + .5f) * step
            drawLine(tint.copy(.7f), Offset(start,y),
                Offset(minOf(size.width - 2,start + code.length * size.width / 84f),y), 1.2f)
        }
        val markerY = (((preview ?: hover?.takeIf{nativePointer})?.minus(1) ?: current) + .5f) * step
        drawLine(Color.White, Offset(0f,markerY), Offset(size.width,markerY), 2f)
    }
}
