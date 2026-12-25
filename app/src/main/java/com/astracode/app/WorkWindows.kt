package com.astracode.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.astracode.ui.theme.*
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@Composable
internal fun AgentWindow(onDismissRequest: () -> Unit, title: @Composable () -> Unit,
    text: @Composable () -> Unit, confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit) {
    StudioWindow("Workspace agent","Review changes before applying them", Icons.Outlined.AutoAwesome,onDismissRequest) {
        title()
        Box(Modifier.fillMaxWidth().weight(1f).glass().padding(11.dp)) { text() }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.glass()) { confirmButton() }
            dismissButton()
        }
    }
}

private data class Stack(val icon: ImageVector, val type: String, val framework: String, val language: String, val color: Color)
private val stacks = mapOf(
    ProjectStarter.WEB to Stack(Icons.Outlined.Language, "Web", "HTML5", "HTML / CSS", Aurora),
    ProjectStarter.ANDROID to Stack(Icons.Outlined.PhoneAndroid, "Mobile", "Android", "Kotlin", Mint),
    ProjectStarter.OFFLINE_NOTES to Stack(Icons.Outlined.Description, "App template", "Android", "Kotlin", Mint),
    ProjectStarter.OFFLINE_TASKS to Stack(Icons.Outlined.CheckCircle, "App template", "Android", "Kotlin", Aurora),
    ProjectStarter.OFFLINE_CALCULATOR to Stack(Icons.Outlined.Memory, "App template", "Android", "Kotlin", Mint),
    ProjectStarter.OFFLINE_INVENTORY to Stack(Icons.Outlined.Layers, "App template", "Android", "Kotlin", Aurora),
    ProjectStarter.APP_FACTORY to Stack(Icons.Outlined.Layers, "App factory", "Android", "Kotlin", Mint),
    ProjectStarter.NODE to Stack(Icons.Outlined.Dns, "Server", "Node.js", "JavaScript", Color(0xFFFFCF52)),
    ProjectStarter.PYTHON to Stack(Icons.Outlined.Dns, "Server", "Flask", "Python", Mint),
    ProjectStarter.CPP to Stack(Icons.Outlined.Memory, "Native", "CMake", "C++", Color(0xFF83ADFF)),
    ProjectStarter.EMPTY to Stack(Icons.Outlined.Folder, "Empty", "None", "Other", Lilac),
)

@Composable
private fun PanelLabel(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp),verticalAlignment = Alignment.CenterVertically) {
        Icon(icon,null,Modifier.size(18.dp),MaterialTheme.colorScheme.secondary)
        Text(text,style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun SegmentBar(labels: List<String>, active: Int, select: (Int) -> Unit) {
    // Equal, connected segments on ordinary phones; a horizontally
    // scrollable rail preserves readable names at narrow large-text sizes.
    val scheme = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth().glass(radius=18).padding(4.dp)) {
        val scrollable = labels.isNotEmpty() && maxWidth / labels.size < (80f * fontScale).dp
        Row(
            Modifier.fillMaxWidth().then(if(scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            labels.forEachIndexed { i,label ->
                val selected = i == active
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = if (selected) scheme.primaryContainer else Color.Transparent,
                    modifier = (if (scrollable) Modifier.widthIn(min=96.dp,max=240.dp) else Modifier.weight(1f))
                        .heightIn(min=48.dp)
                        .selectable(selected=selected,role=Role.Tab,onClick={select(i)})
                ) {
                    Box(Modifier.padding(horizontal=8.dp,vertical=8.dp),contentAlignment = Alignment.Center) {
                        Text(label,style=MaterialTheme.typography.labelLarge,
                            color=if(selected)scheme.onPrimaryContainer else scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Full-width dropdown instead of squeezing many chip buttons into a phone screen. */
@Composable
private fun ProjectDropdown(
    label: String, tag: String, selected: String, choices: List<ProjectChoice>,
    tagFor: (String) -> String = { "$tag-option-$it" }, select: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().glass(radius = 11).heightIn(min = 48.dp)
            .clickable(role = Role.Button) {
                // A custom stack/name text field may still own the IME.
                // Release it before opening the real popup, so choices are
                // not trapped under the keyboard on narrow phone screens.
                focus.clearFocus(force = true)
                keyboard?.hide()
                expanded = true
            }.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
            .testTag(tag).padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(choices.firstOrNull { it.id == selected }?.label.orEmpty(), style = MaterialTheme.typography.bodyMedium)
            }
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "Close $label choices" else "Open $label choices",
                modifier = Modifier.size(20.dp))
        }
        // Keep the popup bounded to the measured form width rather than
        // an unconstrained longest option at large system text sizes.
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = maxWidth.coerceAtMost(280.dp), max = maxWidth).heightIn(max = 320.dp)) {
            choices.forEach { choice ->
                val chosen = choice.id == selected
                DropdownMenuItem(text = { Text(choice.label) }, modifier = Modifier.semantics { this.selected = chosen }.testTag(tagFor(choice.id)),
                    trailingIcon = if (chosen) {
                        { Icon(Icons.Outlined.CheckCircle, contentDescription = "Selected", modifier = Modifier.size(18.dp)) }
                    } else null,
                    onClick = { expanded = false; select(choice.id) })
            }
        }
    }
}

@Composable
private fun ProjectCustomInput(label: String, value: String, tag: String, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(value, { change(it.filterNot(Char::isISOControl).take(80)) },
        modifier = Modifier.fillMaxWidth().testTag(tag), label = { Text("$label (required)") }, singleLine = true,
        isError = value.isNotEmpty() && value.isBlank(), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            // Finish this custom value before continuing through the other
            // dropdowns. A focused text field otherwise repeatedly requests
            // visibility while the user scrolls the narrow IME-sized form.
            focus.clearFocus(force = true)
            keyboard?.hide()
        }))
}

@Composable
internal fun ProjectWindow(name: String, rename: (String) -> Unit, setup: ProjectSetup,
    choose: (ProjectSetup) -> Unit, existing: List<String>, openFolder: () -> Unit, close: () -> Unit,
    problem: String? = null,
    create: (Boolean,Boolean,CloneSource?,Boolean) -> Unit) {
    var useChat by remember { mutableStateOf(false) }
    var repository by remember { mutableStateOf("") }
    var auth by remember { mutableStateOf(GitAuth.PUBLIC) }
    val remote = com.astracode.connectors.ProjectClone.githubUrl(repository.trim().removePrefix("git@github.com:"))
    var tab by remember { mutableIntStateOf(0) }
    var options by remember { mutableStateOf(false) }
    val formScroll = rememberScrollState()
    // Opening the options reveals their controls at the beginning of the
    // form, not underneath the fixed Create footer or a long note.
    LaunchedEffect(options) { if (options) formScroll.scrollTo(0) }
    // The four tabs share one scroll viewport. Do not carry an old template
    // list's offset into a new scaffold, clone or import form.
    LaunchedEffect(tab) { formScroll.scrollTo(0) }
    LaunchedEffect(problem) { if (problem != null) formScroll.scrollTo(0) }
    var readme by remember { mutableStateOf(false) }
    var ignore by remember { mutableStateOf(false) }
    val duplicate = existing.any { it.equals(name.trim(),ignoreCase = true) }
    val nameProblem=projectNameProblem(name)
    val invalidName=name.isNotEmpty()&&nameProblem!=null
    val context = LocalContext.current
    val selected = setup.starter
    val starterContents = remember(selected) {
        if (selected == ProjectStarter.EMPTY) emptyList() else runCatching {
            fun files(starter:ProjectStarter):List<String> {
                if (starter == ProjectStarter.PYTHON) return pythonBackendStarterPaths
                val base=if(starter.activityTemplate!=null || starter==ProjectStarter.ANDROID)"android" else starter.name.lowercase()
                val paths=context.assets.open("starters/$base.json").bufferedReader().use {
                    JSONObject(it.readText()).keys().asSequence().toList().sorted()
                }.map{path->if(starter.activityTemplate!=null && path.endsWith("/MainActivity.kt"))path.substringBeforeLast('/')+"/"+starter.activityTemplate+".kt" else path}
                return if(base=="android")paths+listOf("gradlew","gradlew.bat","gradle/wrapper/gradle-wrapper.jar","gradle/wrapper/gradle-wrapper.properties")+
                    listOfNotNull(starter.activityTemplate?.let{"app/src/test/java/dev/astra/starter/"+it+"Test.kt"})+
                    (if(selected!=ProjectStarter.APP_FACTORY)listOf(PROJECT_LABEL_RESOURCE_PATH) else emptyList())
                else paths
            }
            if(selected==ProjectStarter.APP_FACTORY)files(ProjectStarter.OFFLINE_NOTES).map{"products/notes/"+it}+
                files(ProjectStarter.OFFLINE_TASKS).map{"products/tasks/"+it}+listOf("README.md","build-products.sh")
            else files(selected)
        }.getOrDefault(emptyList())
    }
    val contents = starterContents + if (setup.hasSelection) {
        listOf("astracode-project.json") + if (selected == ProjectStarter.EMPTY) listOf("README.md") else emptyList()
    } else emptyList()
    StudioWindow("Create Project","Scaffold a new project with your preferred stack",Icons.Outlined.Layers,close) {
        // StudioWindow creates a separate Dialog owner. Resolve the focus
        // manager and keyboard controller here, not in the parent activity
        // composition: clearing that owner's focus does not clear our input.
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        fun finishInput() {
            focus.clearFocus(force = true)
            keyboard?.hide()
        }
        val nameKeyboardActions = KeyboardActions(onDone = { finishInput() })
        val density = LocalDensity.current
        val imeVisible = WindowInsets.ime.getBottom(density) > 0
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Large system text and short/IME-sized windows must leave a
            // usable scrolling form. Keep the create action and Options
            // pinned; only the secondary chat choice and readiness move into
            // the form when a large-text footer would consume that space.
            val inlineFooter = density.fontScale > 1.3f && (maxHeight < 500.dp || maxWidth < 320.dp)
            val actionTab = tab == 0 || tab == 3
            val enabled = nameProblem==null && !duplicate && (if (tab == 3) remote != null else setup.valid)
            val readiness = when {
                duplicate -> "Choose a different name."
                nameProblem != null -> nameProblem
                tab == 3 && remote == null -> "Enter a valid GitHub repository."
                tab == 0 && !setup.valid -> "Complete every required custom stack choice."
                else -> null
            }
            @Composable fun readinessText() {
                if (readiness != null) Text(readiness, Modifier.fillMaxWidth().testTag("project-create-readiness")
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.fillMaxSize()) {
                SegmentBar(listOf("Scaffold","Templates","Import","Clone"),tab) { next ->
                    if (tab != next) { finishInput(); tab = next }
                }
                Spacer(Modifier.height(4.dp))
                if (tab == 0) {
                    // Keep the entire disclosure button outside the clipped scrolling
                    // viewport. In a short phone form the final row can otherwise
                    // appear partially visible but be hard to tap above Create.
                    OutlinedButton(
                        onClick = {
                            finishInput()
                            options = !options
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics { stateDescription = if (options) "Expanded" else "Collapsed" }
                            .testTag("project-options"),
                        shape = MaterialTheme.shapes.medium,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Icon(Icons.Outlined.Settings, null, Modifier.size(18.dp))
                        Text("Options", Modifier.weight(1f).padding(horizontal = 9.dp),
                            style = MaterialTheme.typography.titleSmall)
                        Icon(if (options) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    }
                    Spacer(Modifier.height(4.dp))
                }
                // Measure and clip a fixed viewport independently of the scrolling
                // content's semantics (which can describe the translated content).
                Box(Modifier.weight(1f).fillMaxWidth().glass().testTag("project-form-scroll")) {
                    Column(Modifier.fillMaxSize().verticalScroll(formScroll).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (problem != null) {
                            Text(problem, Modifier.fillMaxWidth().testTag("project-create-problem")
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        if (inlineFooter && actionTab) readinessText()
                        if (tab == 3) {
                            PanelLabel(Icons.Outlined.AccountTree,"GitHub repository")
                            SegmentBar(GitAuth.entries.map { it.label }, auth.ordinal) {
                                finishInput(); auth = GitAuth.entries[it]
                            }
                            if (auth == GitAuth.PAT) Note("Connect your token in GitHub with repository contents read access.")
                            if (auth == GitAuth.SSH) Note("Install git and openssh in Terminal. Register ~/.ssh/id_ed25519.pub with GitHub. The matching key must work without a prompt.")
                            OutlinedTextField(repository,{ repository = it },Modifier.fillMaxWidth().testTag("clone-source"),
                                singleLine = true,label = { Text("Repository") },placeholder = { Text("owner/repository") },
                                isError = repository.isNotBlank() && remote == null,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = nameKeyboardActions)
                            OutlinedTextField(name,rename,Modifier.fillMaxWidth().testTag("clone-project-name"),
                                singleLine = true,isError = duplicate||invalidName,label = { Text("Project Name") },
                                placeholder = { Text("my-app") },leadingIcon = { Icon(Icons.Outlined.Folder,null) },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = nameKeyboardActions,shape = RoundedCornerShape(11.dp))
                            if (duplicate) Text("Choose a different name",color = MaterialTheme.colorScheme.error)
                            else if(invalidName)Text(requireNotNull(nameProblem),color=MaterialTheme.colorScheme.error)
                            Note("Clones Git history into a new private project. Choose a small repository without symlinks or submodules. Review its scripts before building.")
                        } else if (tab == 2) {
                            PanelLabel(Icons.Outlined.FolderOpen,"Open an existing project")
                            Note("Choose a project folder with Android’s file picker. Edits stay in that folder.")
                            Button({finishInput();openFolder()},modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Icon(Icons.Outlined.FolderOpen,null,Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Choose folder")
                            }
                        } else if (tab == 1) {
                            stacks.forEach { (starter,stack) ->
                                Column(Modifier.fillMaxWidth().glass(selected == starter).heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) { finishInput(); choose(ProjectSetup.fromStarter(starter)); tab = 0 }
                                    .testTag("project-template-" + starter.name)
                                    .padding(10.dp),verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    PanelLabel(stack.icon,starter.title)
                                    Note(starter.hint.ifEmpty { "Start with an empty folder" })
                                }
                            }
                        } else {
                            if (options) {
                                ProjectOption("README.md", "project-create-readme", readme) { readme = it }
                                ProjectOption(".gitignore", "project-create-ignore", ignore) { ignore = it }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            OutlinedTextField(name,rename,Modifier.fillMaxWidth().testTag("workspace-create-name"),
                                label = { Text("Project Name") },placeholder = { Text("my-app") },
                                leadingIcon = { Icon(Icons.Outlined.Folder,null) },singleLine = true,isError = duplicate||invalidName,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = nameKeyboardActions,shape = RoundedCornerShape(11.dp))
                            if (duplicate) Text("Choose a different name",color = MaterialTheme.colorScheme.error)
                            else if(invalidName)Text(requireNotNull(nameProblem),color=MaterialTheme.colorScheme.error)
                            Row(Modifier.fillMaxWidth().glass(radius = 11).heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { finishInput(); tab = 2 }
                                .testTag("project-location").padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.FolderOpen,null,Modifier.size(20.dp),tint = MaterialTheme.colorScheme.secondary)
                                Column(Modifier.weight(1f)) {
                                    Text("Location",style = MaterialTheme.typography.labelSmall,color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("AstraCode / Private projects",style = MaterialTheme.typography.bodyMedium)
                                }
                                Icon(Icons.Outlined.ChevronRight,"Import existing folder",Modifier.size(19.dp))
                            }
                            ProjectDropdown("Framework / Stack", "project-framework", setup.framework,
                                projectFrameworks.map { ProjectChoice(it.id, it.label) },
                                tagFor = { id ->
                                    // Retain stable test selectors for existing bundled starter choices.
                                    projectFrameworks.first { it.id == id }.starter.takeIf { it != ProjectStarter.EMPTY }
                                        ?.let { "starter-" + it.name } ?: "framework-option-" + id
                                }) { choose(setup.chooseFramework(it)) }
                            if (setup.framework == PROJECT_OTHER) ProjectCustomInput(
                                "Custom framework", setup.customFramework, "project-custom-framework"
                            ) { choose(setup.copy(customFramework = it)) }
                            ProjectDropdown("Programming language", "project-language", setup.language, projectLanguages) {
                                choose(setup.copy(language = it))
                            }
                            if (setup.language == PROJECT_OTHER) ProjectCustomInput(
                                "Custom language", setup.customLanguage, "project-custom-language"
                            ) { choose(setup.copy(customLanguage = it)) }
                            ProjectDropdown("Target device / platform", "project-target", setup.target, projectTargets) {
                                choose(setup.copy(target = it))
                            }
                            if (setup.target == PROJECT_OTHER) ProjectCustomInput(
                                "Custom target", setup.customTarget, "project-custom-target"
                            ) { choose(setup.copy(customTarget = it)) }
                            if (selected.activityTemplate != null || selected == ProjectStarter.APP_FACTORY) {
                                Note("Product template: " + selected.title)
                            }
                            Column(Modifier.fillMaxWidth().testTag("project-setup-summary").padding(horizontal = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Note(setup.hint)
                                if (setup.hasSelection) Note("Framework selection suggests defaults. Change language and target as needed. Toolchain support depends on the target; selecting a stack does not install tools.")
                            }
                            if (options && contents.isNotEmpty()) {
                                PanelLabel(Icons.Outlined.Description, "Included files")
                                Note(contents.joinToString("\n"))
                            }
                        }
                        if (inlineFooter && actionTab) {
                            Column(Modifier.fillMaxWidth().testTag("project-inline-footer")) {
                                ProjectOption("Continue in AstraCode chat", "create-with-chat", useChat) { useChat = it }
                            }
                        }
                    }
                }
                if (actionTab) {
                    if (!inlineFooter) {
                        // At rest explain disabled Create; during editing the actual
                        // name/custom fields remain the validation location.
                        if (!imeVisible) readinessText()
                        ProjectOption("Continue in AstraCode chat", "create-with-chat", useChat) { useChat = it }
                    }
                    Button(
                        onClick = {
                            finishInput()
                            create(readme, ignore, if (tab == 3 && remote != null) CloneSource(remote, auth) else null, useChat)
                        },
                        enabled = enabled, shape=MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth().padding(vertical=4.dp)
                            .heightIn(min=48.dp).testTag("workspace-create-confirm")
                    ) {
                        Icon(if(tab == 3) Icons.Outlined.AccountTree else Icons.Outlined.Add,null,Modifier.size(20.dp))
                        Spacer(Modifier.width(9.dp))
                        Text(if (tab == 3) "Clone Project" else "Create Project")
                    }
                }
            }
        }
    }
}

/** A whole option row is one accessible checkbox. Separate rows also
 * avoid clipping checkbox labels when the system text size is enlarged. */
@Composable
private fun ProjectOption(label: String, tag: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = checked, role = Role.Checkbox, onValueChange = change)
        .testTag(tag).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Checkbox(checked, onCheckedChange = null)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

private data class ConsoleDisplay(val content:AnnotatedString,val bounded:Boolean)

@Composable
internal fun ConsoleText(output: String,modifier: Modifier=Modifier,textTag:String="terminal-output"){
    val scroll=rememberScrollState()
    val context=LocalContext.current
    val scheme=MaterialTheme.colorScheme
    var following by remember{mutableStateOf(true)}
    val display by produceState(ConsoleDisplay(AnnotatedString(""),false),output,scheme.primary,scheme.secondary,scheme.error,scheme.onSurface){
        value=withContext(Dispatchers.Default){
            val ctx=currentCoroutineContext()
            val tail=output.takeLast(96*1024)
            var start=tail.length
            var lines=0
            while(start>0&&lines<2000){if(tail[--start]=='\n')lines++}
            if(start>0)start++
            val annotated=buildAnnotatedString{
                tail.substring(start).lineSequence().forEachIndexed{index,line->
                    if(index%128==0)ctx.ensureActive()
                    val tint=when{
                        line.startsWith("$ ")->scheme.primary
                        line.startsWith("[exit 0 ")->scheme.secondary
                        line.startsWith("[exit ")||line.startsWith("Terminal error")||line.startsWith("[command timed")->scheme.error
                        else->null
                    }
                    if(tint==null){append(line);append("\n")}else withStyle(SpanStyle(color=tint)){append(line);append("\n")}
                }
            }
            ConsoleDisplay(annotated,start>0||tail.length<output.length)
        }
    }
    LaunchedEffect(display,following){if(following){withFrameNanos{};scroll.scrollTo(scroll.maxValue)}}
    Column(modifier){
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            Text("Output",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,color=scheme.onSurface)
            TextButton({following=!following},modifier=Modifier.heightIn(min=48.dp).testTag("console-follow-toggle")){
                Text(if(following)"Pause follow" else "Follow",style=MaterialTheme.typography.labelMedium)
            }
            IconButton({
                val clipboard=context.getSystemService(android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("AstraCode retained output",cleaned(output)))
            },enabled=output.isNotEmpty()){Icon(Icons.Outlined.ContentCopy,"Copy retained output",Modifier.size(20.dp))}
        }
        if(display.bounded)Note("Showing latest bounded lines. Copy retains the available output.")
        Surface(Modifier.fillMaxWidth().weight(1f),shape=MaterialTheme.shapes.medium,
            color=scheme.surfaceContainerLowest) {
            Box(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal=10.dp,vertical=8.dp)){
                SelectionContainer{
                    Text(if(output.isEmpty())AnnotatedString("")else display.content,Modifier.fillMaxWidth().testTag(textTag),
                        color=scheme.onSurface,fontFamily=FontFamily.Monospace,fontSize=13.sp,lineHeight=19.sp)
                }
            }
        }
    }
}

@Composable
internal fun TerminalWindow(workspace: String, directory: String, shell: String, privateWorkspace: Boolean,
    command: String, edit: (String) -> Unit, output: String, clear: () -> Unit,
    busy: Boolean, reviewing: Boolean, run: () -> Unit, buildLog: String, close: () -> Unit, terminal: EmbeddedTerminal, interactive: Boolean,
    design: ScreenDesign = ScreenDesign(DesignScreen.Terminal), options: AstraWorkspaceOptions = AstraWorkspaceOptions(),
    blocks:TerminalRecordBook?=null,openTerminalLink:((String,Int)->Unit)?=null,openTerminalLocal:((String)->Unit)?=null,ptyRecords:ProjectRecords?=null,initialPro:Boolean=false,cancelQuick:(()->Unit)?=null,
    quickStopping:Boolean=false,quickFinishing:Boolean=false,taskGate:TerminalProjectTaskGate?=null) {
    val shortcutContext=LocalContext.current
    var page by remember { mutableIntStateOf(if (interactive) 3 else 0) }
    var history by remember { mutableStateOf(emptyList<String>()) }
    var index by remember { mutableIntStateOf(0) }
    var help by remember { mutableStateOf(false) }
    StudioWindow("Terminal","Run commands, build, and manage your project",Icons.Outlined.Terminal,close) {
        val typing = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        val availableTabs = design.visibleOrder
        val ids = design.screen.controls.keys.toList()
        val activeId = ids.getOrElse(page) { "quick" }
        LaunchedEffect(availableTabs) { if (activeId !in availableTabs && !initialPro) page = 0 }
        if(!typing){
            if(availableTabs.none{it in design.screen.addedInV3})SegmentBar(availableTabs.map(design::label),availableTabs.indexOf(activeId).coerceAtLeast(0)){page=ids.indexOf(availableTabs[it])}
            else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(design.spacing.gap.dp)){
                availableTabs.forEach{id->
                    val action=id in design.screen.addedInV3
                    val allowed=when(id){"copy_output"->page==0 && output.isNotBlank() && !busy;"clear_output"->page==0 && !busy;"shell_details"->true;else->true}
                    FilterChip(if(action)id=="shell_details"&&help else id==activeId,{
                        when(id){
                            "copy_output"->{
                                val clipboard=shortcutContext.getSystemService(android.content.ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("AstraCode terminal output",cleaned(output)))
                                android.widget.Toast.makeText(shortcutContext,"Copied redacted Quick Run output",android.widget.Toast.LENGTH_SHORT).show()
                            }
                            "clear_output"->clear()
                            "shell_details"->help=!help
                            else->page=ids.indexOf(id)
                        }
                    },label={Text(design.label(id))},enabled=allowed,modifier=Modifier.heightIn(min=48.dp).testTag("design-terminal-action-"+id))
                }
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f).padding(vertical = (design.spacing.gap + 2).dp).glass()) {
            val scheme = MaterialTheme.colorScheme
            // Header, actual session status, and terminal path have separate
            // space. Cancel remains a real button even at larger font sizes.
            Column(Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh)
                .padding(horizontal=12.dp,vertical=4.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Surface(shape=MaterialTheme.shapes.small,color=scheme.secondaryContainer,
                        modifier=Modifier.size(34.dp)) {
                        Box(contentAlignment=Alignment.Center) {
                            Icon(Icons.Outlined.Terminal,null,Modifier.size(20.dp),tint=scheme.onSecondaryContainer)
                        }
                    }
                    Text(if (privateWorkspace) workspace else "Private terminal",Modifier.weight(1f),
                        style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                    IconButton({ help = !help }) { Icon(Icons.Outlined.Info,"Shell details") }
                    if (page == 0) IconButton(clear,enabled = !busy) { Icon(Icons.Outlined.DeleteOutline,"Clear") }
                }
                if(!typing||busy||reviewing) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    val status = when {
                        quickStopping&&page==0 -> "Stopping · "
                        quickFinishing&&page==0 -> "Refreshing · "
                        reviewing&&page==0 -> "Review · "
                        busy&&page==0 -> "Running · "
                        page==0 -> "Ready"
                        page==1 -> "Command history"
                        page==2 -> "Build output"
                        else -> "Interactive shell"
                    }
                    Text(status,Modifier.weight(1f).testTag("terminal-session-status"),
                        style=MaterialTheme.typography.labelMedium,
                        color=if(page==0&&(busy||reviewing))scheme.primary else scheme.onSurfaceVariant)
                    if(busy&&(cancelQuick!=null||quickStopping))TextButton({cancelQuick?.invoke()},enabled=cancelQuick!=null&&!quickStopping,
                        modifier=Modifier.heightIn(min=48.dp).testTag("terminal-cancel-quick")){Text(if(quickStopping)"Stopping…" else "Cancel")}
                }
                if(!typing)Text(directory,Modifier.padding(bottom=4.dp),color=scheme.onSurfaceVariant,
                    maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall)
            }
            if (help) Text("Termux Bash · $shell\nEach command runs with app permissions in a new shell. Only a literal standalone cd persists in Quick Run; compound commands run normally in one shell. Quote folder names with spaces. The Termux tab keeps an interactive session open.",
                Modifier.padding(10.dp),style = MaterialTheme.typography.bodySmall)
            if (!privateWorkspace) Text("Linked folders use a separate private shell directory.",Modifier.padding(8.dp),
                color = MaterialTheme.colorScheme.secondary,style = MaterialTheme.typography.bodySmall)
            when (page) {
                1 -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(10.dp)) {
                    PanelLabel(Icons.Outlined.History,"This session")
                    if (history.isEmpty()) Note("No commands yet")
                    history.asReversed().forEach { line ->
                        Text(line,Modifier.fillMaxWidth().clickable(enabled = !busy) { edit(line); page = 0 }.padding(10.dp),
                            fontFamily = FontFamily.Monospace)
                    }
                    blocks?.let { TerminalBlocksPanel(it,busy,openTerminalLink,openTerminalLocal) }
                }
                3 -> {
                    TerminalMultiplexerPane(terminal, directory, Modifier.fillMaxWidth().weight(1f), options,ptyRecords,initialPro=initialPro,taskGate=taskGate)
                }
                2 -> ConsoleText(buildLog.ifBlank { "No build output yet" },Modifier.fillMaxWidth().weight(1f).padding(10.dp))
                else -> {
                    ConsoleText(output.ifEmpty { "$ " },Modifier.fillMaxWidth().weight(1f).padding(10.dp))
                    BlueprintActivityStrip(busy&&page==0,when{
                        quickStopping->"Stop requested · waiting for cleanup…"
                        quickFinishing->"Refreshing project files…"
                        else->"Running command…"
                    },tag="quick-run-activity")
                    TerminalCompletionRow(terminal,directory,command,edit,busy || reviewing,taskGate=taskGate)
                    if (!typing || !reviewing) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (label in listOf("ls -la","pwd","git status","npm run dev","npm run build","npm test","./gradlew tasks")) {
                            OutlinedButton({ edit(label) }, enabled = !busy) { Text(label,fontSize = 12.sp) }
                        }
                    }
                    if (reviewing) Text("From chat · Review the whole script before running with app permissions.",
                        Modifier.padding(horizontal = 10.dp),color = MaterialTheme.colorScheme.primary,style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(command,edit,Modifier.fillMaxWidth().padding(8.dp).testTag("terminal-command-input"),
                        enabled = !busy,maxLines = if (reviewing) 6 else 3,shape = MaterialTheme.shapes.medium,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        placeholder = { Text("Type a command…") },leadingIcon = { Text("$") },
                        trailingIcon = {
                            IconButton({
                                history = (history + command).takeLast(40)
                                index = history.size
                                run()
                            },enabled = !busy && command.isNotBlank(),modifier = Modifier.padding(4.dp)
                                .size(48.dp).background(
                                    if(!busy&&command.isNotBlank())scheme.primary else scheme.surfaceContainerHighest,
                                    MaterialTheme.shapes.medium
                                ).testTag("terminal-run-command")) {
                                Icon(Icons.Outlined.Send,"Run",tint=if(!busy&&command.isNotBlank())scheme.onPrimary else scheme.onSurfaceVariant)
                            }
                        })
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton({ edit("") },enabled = !busy) { Text("Esc") }
                        IconButton({ index--; edit(history[index]) },enabled = !busy && index > 0) {
                            Icon(Icons.Outlined.ArrowUpward,"Previous command")
                        }
                        IconButton({ index++; edit(history.getOrNull(index).orEmpty()) },enabled = !busy && index < history.size) {
                            Icon(Icons.Outlined.ArrowDownward,"Next command")
                        }
                        for (symbol in listOf("..","/","-","|","&&","~")) {
                            TextButton({ edit(command + symbol) },enabled = !busy) { Text(symbol) }
                        }
                    }
                }
            }
        }
    }
}
