package com.astracode.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.*
import com.astracode.ui.theme.BlueprintLabel
import com.astracode.ui.theme.glass
import org.json.JSONObject
import org.json.JSONArray

internal class Bench(val run:DevelopmentRun,val owner:CoroutineScope,val system:AstraSystem=AstraSystem.CORE) {
    val idle get() = run.loaded && !run.active && !run.pending
    val cfg get() = run.benchSettings
    var data by mutableStateOf<Map<String,String>>(emptyMap())
    var report by mutableStateOf("")
    operator fun get(k:String) = data[k].orEmpty()
    fun set(k:String,v:String) { data = data + (k to v) }
    fun action(title:String,block:suspend DevelopmentRun.()->String) = actionFor(system,title,block)
    fun actionFor(system:AstraSystem,title:String,block:suspend DevelopmentRun.()->String) {
        run.launchSystem(owner,title,system) {
            this@Bench.report = ""
            this@Bench.report = block().take(28000)
        }
    }
    @Composable fun input(key:String,title:String,max:Int=512,secret:Boolean=false,lines:Int=1) {
        OutlinedTextField(get(key),{ set(key,it.take(max)) },label={Text(title)},enabled=idle,
            modifier=Modifier.fillMaxWidth(),singleLine=lines==1,maxLines=lines,
            visualTransformation=if (secret) PasswordVisualTransformation() else VisualTransformation.None)
    }
    @Composable fun button(text:String,allowed:Boolean=true,action:()->Unit) {
        OutlinedButton(action,enabled=idle && allowed) { Text(text) }
    }
    @Composable fun task(text:String,allowed:Boolean=true,block:suspend DevelopmentRun.()->String) {
        button(text,allowed) { action(text,block) }
    }
    @Composable fun operatingTask(system:AstraSystem,text:String,allowed:Boolean=true,block:suspend DevelopmentRun.()->String) {
        button(text,allowed){actionFor(system,text,block)}
    }
    @Composable fun choices(values:List<String>,current:String,update:(String)->Unit) {
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            values.forEach { v -> FilterChip(current==v,{ update(v) },{ Text(v) },enabled=idle) }
        }
    }
    @Composable fun flag(key:String,title:String) {
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(get(key)=="on",{set(key,if (it) "on" else "off")},enabled=idle)
            Text(title,style=MaterialTheme.typography.bodyMedium)
        }
    }
}

internal suspend fun DevelopmentRun.configureBench(update:Map<String,String>) {
    require(update.values.all { it==cleaned(it) }) { "Remove credentials before saving" }
    val changes = benchSettings+update
    withContext(Dispatchers.IO) { records.save("workbench",changes) }
    benchSettings = changes
}
internal suspend fun DevelopmentRun.readSources() = withContext(Dispatchers.IO) { projectSources(storage) }
internal suspend fun DevelopmentRun.makeFiles(files:Map<String,String>) {
    check(!dirty() && !pending)
    require(files.keys.none { storage.exists(it) }) { "Choose a location without existing files" }
    checkpoint()
    applyBatch(files.map { Revision(it.key,null,it.value) },true)
}
internal fun DevelopmentRun.backend(folder:String):Map<String,String> {
    require(folder.isEmpty() || folder.matches(Regex("[a-zA-Z][a-zA-Z0-9_-]{0,48}")))
    return pythonBackendStarterFiles(app.assets).mapKeys { (name, _) ->
        if (folder.isEmpty()) name else "$folder/$name"
    }
}

@Composable
internal fun Workbench(run:DevelopmentRun,owner:CoroutineScope,access:ChatAccess,openTerminal:()->Unit=access.openTerminal,scrollTop:suspend ()->Unit={},gitMutationGate:GitProMutationGate?=null,gitMutationBusy:Boolean=false,open:(StudioPage)->Unit) {
    val experience=rememberAstraExperience()
    var category by rememberSaveable(run.workspace){mutableStateOf("All")}
    var query by rememberSaveable(run.workspace){mutableStateOf("")}
    var activeId by rememberSaveable(run.workspace){mutableStateOf<String?>(null)}
    var legacyPage by rememberSaveable(run.workspace){mutableStateOf<String?>(null)}
    val selected=WorkbenchFeature.entries.firstOrNull{it.id==activeId}
    val page=selected?.category?:legacyPage
    LaunchedEffect(activeId,legacyPage){scrollTop()}
    val canOpen=run.loaded&&!run.active&&!gitMutationBusy
    fun back(){activeId=null;legacyPage=null}
    fun showLegacy(name:String){if(name !in setOf("All","Advanced") && experienceWorkbenchAllowed(name,experience)){activeId=null;legacyPage=name}}
    LaunchedEffect(experience.disabled,run.active,activeId,legacyPage,gitMutationBusy){
        if(!run.active&&!gitMutationBusy){
            if(selected?.visible(experience)==false || legacyPage?.let{!experienceWorkbenchAllowed(it,experience)}==true)back()
            if(category!="All"&&!experienceWorkbenchAllowed(category,experience))category="All"
        }
    }
    BackHandler(enabled=page!=null&&!run.active&&!gitMutationBusy){back()}
    val b=remember(run,activeId,legacyPage){Bench(run,owner,selected?.system?:astraWorkbenchSystem(legacyPage.orEmpty()))}
    if(page!=null)WorkbenchFocusedHeader(selected,page,canOpen,::back)
    if(run.active){
        BlueprintActivityStrip(true,"Task in progress",tag="workbench-task-activity")
        TextButton({run.cancel()}){Text("Stop")}
    }
    val anchor=remember{BringIntoViewRequester()}
    Column(Modifier.fillMaxWidth().glass(radius=8).bringIntoViewRequester(anchor).padding(10.dp)){
        BlueprintLabel(if(run.active)"ACTIVE TASK" else "TASK STATUS")
        Note(run.status)
    }
    LaunchedEffect(b.report,run.active){
        if(b.report.isNotBlank()||run.status.startsWith("Stopped"))anchor.bringIntoView()
    }
    if(run.pending){
        Note("Recover pending changes in Source tools first.")
        OutlinedButton({open(StudioPage.SOURCE)},enabled=!run.active&&!gitMutationBusy){Text("Open project recovery")}
    }
    if(b.report.isNotBlank()){
        Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
            SelectionContainer{Text(b.report,Modifier.fillMaxWidth().heightIn(max=255.dp).verticalScroll(rememberScrollState()).padding(14.dp),
                style=MaterialTheme.typography.bodySmall)}
        }
        TextButton({b.report=""}){Text("Clear result")}
    }
    if(!run.loaded)return
    if(page==null){
        WorkbenchDirectory(experience,category,query,{category=it},{query=it},canOpen,
            open={feature->
                val destination=feature.studio
                if(feature==WorkbenchFeature.TERMINAL_PRO)openTerminal()
                else if(destination!=null)open(destination)
                else {activeId=feature.id;legacyPage=null}
            },legacy=::showLegacy)
        return
    }
    if(!experienceWorkbenchAllowed(page,experience)&&!gitMutationBusy){Note("Optional module disabled in Experience settings.");return}
    key(activeId,legacyPage){
        if(selected==null){
            // The complete category collection is still available, explicitly selected
            // by the user, for advanced workflows and previous navigation links.
            when(page){
                "Project"->b.projectPage(access,open)
                "Builds"->b.buildPage(open)
                "Agents"->b.agentPage()
                "Devices"->b.devicesPage()
                "Services"->b.servicesPage()
                "Quality"->b.qualityPage()
                "Maintenance"->b.engineering(access)
                "Automation"->b.offlineAutomationPanel()
                "Snapshots"->b.vaultPage(experience,open)
                "Operating"->{b.operatingLayerPage(::showLegacy);b.unlimitedWorkflowPage()}
            }
        }else when(selected){
            WorkbenchFeature.MIND,WorkbenchFeature.INTELLIGENCE,WorkbenchFeature.FORGE,WorkbenchFeature.STUDIO,
            WorkbenchFeature.DROID,WorkbenchFeature.DEBUG,WorkbenchFeature.CAPSULE,WorkbenchFeature.SYNC,
            WorkbenchFeature.GUARDIAN->b.projectPage(access,open,selected)
            WorkbenchFeature.RUNTIME,WorkbenchFeature.ENGINE,WorkbenchFeature.RESOURCES,WorkbenchFeature.WORKERS->b.buildPage(open,selected)
            WorkbenchFeature.SWARM->b.agentPage()
            WorkbenchFeature.BRIDGE->b.bridgeFocusedPage()
            WorkbenchFeature.LAB->b.devicesPage()
            WorkbenchFeature.SERVER->b.servicesPage(initial="Local servers",allowed=listOf("Local servers","Node / Python","Backend"))
            WorkbenchFeature.DATA->b.servicesPage(initial="Local data",allowed=listOf("Local data","SQLite migrations","API explorer"))
            WorkbenchFeature.DEPLOY->b.servicesPage(initial="Deployment pipeline",allowed=listOf("Deployment pipeline","Production feedback","Render backend","Firebase","Supabase","API workflow","API explorer"))
            WorkbenchFeature.QUALITY->b.qualityPage()
            WorkbenchFeature.HEALTH->b.engineering(access)
            WorkbenchFeature.VAULT->b.vaultPage(experience,open)
            WorkbenchFeature.AUTOMATION->b.offlineAutomationPanel()
            WorkbenchFeature.OPERATING->{b.operatingLayerPage(::showLegacy);b.unlimitedWorkflowPage()}
            WorkbenchFeature.NETWORK_PRO->b.advancedNetworkPanel()
            WorkbenchFeature.TOOLCHAIN_PRO->b.advancedToolchainPanel()
            WorkbenchFeature.DEVICE_PRO->b.advancedDevicePage(access)
            WorkbenchFeature.WORKSPACE_PRO->b.advancedWorkspacePage(access)
            WorkbenchFeature.TERMINAL_PRO->Unit // opens the actual Pro terminal overlay directly
            WorkbenchFeature.GIT_PRO->{
                val local=run.storage as? FileManagementSystem
                if(local==null||!access.privateProject)Note("Git Pro needs a private project folder.")
                else GitProPanel(local.rootDirectory.toFile(),run.dirty()||run.active,gitMutationGate)
            }
            WorkbenchFeature.PREVIEW_PRO->b.advancedPreviewPanel(access.privateProject)
            WorkbenchFeature.EDITOR_X->b.advancedEditorXPanel(access.privateProject)
            WorkbenchFeature.ASSETS->b.advancedAssetsPanel(access)
            WorkbenchFeature.ARCHITECT->b.advancedArchitectPanel(access)
            WorkbenchFeature.KERNEL->b.kernelPage(::showLegacy)
            WorkbenchFeature.SANDBOX->b.sandboxPage()
            WorkbenchFeature.DOCTOR->b.doctorPage()
            WorkbenchFeature.BLOCKS->b.advancedBlocksPage()
            WorkbenchFeature.BENCH->b.advancedBenchmarkPage()
            WorkbenchFeature.ZERO->b.zeroPage()
            WorkbenchFeature.TEST_EVIDENCE->b.testEvidencePanel(access)
            WorkbenchFeature.WORKSPACE_PROBLEMS->b.workspaceProblemsPanel(access)
            WorkbenchFeature.CANVAS,WorkbenchFeature.RELEASE->Unit // routed directly to Studio's real panel from the directory
        }
    }
}

@Composable
private fun Bench.vaultPage(experience:AstraExperiencePrefs,open:(StudioPage)->Unit) {
    ActionRow("Project recovery center","Interrupted transactions, drafts and multi-file undo",{open(StudioPage.SOURCE)})
    credentialVaultPanel();protectedTextWorkspacePanel();protectedLeasePanel();vaultHistoryPanel()
    if(ExperienceModule.SNAPSHOTS !in experience.disabled)revisions()
    else Note("Optional snapshot history hidden in Experience settings. Protection and recovery remain available.")
}

@Composable
private fun Bench.projectPage(access:ChatAccess,open:(StudioPage)->Unit,focus:WorkbenchFeature?=null) {
    var graph by remember { mutableStateOf<ProjectLens?>(null) }
    var results by remember { mutableStateOf<List<Landmark>>(emptyList()) }
    var selectedReference by remember(graph) { mutableStateOf<String?>(null) }
    var inspectedSymbol by remember(graph) { mutableStateOf<Pair<String, SymbolOccurrenceResult>?>(null) }
    var qualifiedMatches by remember(graph) { mutableStateOf<List<JvmProjectSymbol>>(emptyList()) }
    var selectedQualified by remember(graph) { mutableStateOf<JvmProjectSymbol?>(null) }
    var qualifiedReferences by remember(graph) { mutableStateOf<Pair<JvmProjectSymbol,JvmReferenceResult>?>(null) }
    LaunchedEffect(graph,selectedQualified) {
        qualifiedReferences=null
        val lens=graph ?:return@LaunchedEffect
        val symbol=selectedQualified ?:return@LaunchedEffect
        qualifiedReferences=symbol to withContext(Dispatchers.Default) { lens.qualifiedReferences(symbol) }
    }
    LaunchedEffect(graph, selectedReference) {
        inspectedSymbol = null
        val index = graph ?: return@LaunchedEffect
        val name = selectedReference ?: return@LaunchedEffect
        val hits = withContext(Dispatchers.Default) { index.occurrences(name) }
        inspectedSymbol = name to hits
    }
    if(focus==null||focus==WorkbenchFeature.INTELLIGENCE){
        customSyntaxGrammarPanel()
        localTextMatePanel()
        localStructurePanel{path,line->access.jump?.invoke(path,line)}
        offlineRegexPanel()
    }
    if(focus==null||focus==WorkbenchFeature.STUDIO){
        editorAppearancePanel()
        threeWayEditorPanel()
        editorProjectNotesPanel{path,line->access.jump?.invoke(path,line)}
    }
    if(focus==null||focus==WorkbenchFeature.MIND)persistentKnowledgePanel()
    if(focus==null||focus==WorkbenchFeature.SYNC){
        developmentHandoffPanel()
        crossDeviceSyncPage()
    }
    if(focus==null||focus==WorkbenchFeature.CAPSULE){
        portableCapsulePanel()
        runtimeCapsulePacketPanel()
        timeMachinePage()
    }
    if(focus==null||focus==WorkbenchFeature.MIND){
        contextGraphPanel()
        digitalTwinPage{path,line->access.jump?.invoke(path,line)}
    }
    if(focus==null||focus==WorkbenchFeature.FORGE)productFactoryPage()
    if(focus==null||focus==WorkbenchFeature.DROID){
        offlineDroidSourcePanel(access.privateProject)
        offlineDroidOptimizerPanel(access.privateProject)
    }
    if(focus==null||focus==WorkbenchFeature.DEBUG)offlineTestToolsPanel(access)
    if(focus==null||focus==WorkbenchFeature.INTELLIGENCE){
    functionalSearchPanel { path,line -> access.jump?.invoke(path,line) }
    scopedSymbolPanel { path,line -> access.jump?.invoke(path,line) }
    SectionHeading("Project map")
    Note("Search saved declarations, routes and SQL tables. Links are estimates from source references. Refresh after edits.")
    task("Scan project and compatibility") {
        val files=readSources()
        val lens = withContext(Dispatchers.Default) { ProjectLens(files).also { it.links;it.qualifiedJvm } }
        graph=lens
        withContext(Dispatchers.Default) { "${lens.nodes.size} entries · ${lens.qualifiedJvm.symbols.size} qualified JVM declarations · ${lens.links.values.sumOf { it.size }} links\n"+importReport(files) }
    }
    input("search","Symbol, path or concept")
    flag("concept","Include related terms")
    val lens = graph
    val query = get("search")
    val related = get("concept")=="on"
    LaunchedEffect(lens,query,related) {
        delay(200)
        results = withContext(Dispatchers.Default) { lens?.let { if (related) it.discover(query) else it.matches(query) }?.take(30).orEmpty() }
    }
    LaunchedEffect(lens,query) {
        qualifiedMatches=emptyList()
        if(lens==null || query.isBlank())return@LaunchedEffect
        delay(180)
        qualifiedMatches=withContext(Dispatchers.Default) { lens.qualifiedJvm.matches(query).take(20) }
    }
    if (lens!=null) {
        if (results.isEmpty()) Note("No matches")
        Column(Modifier.fillMaxWidth().heightIn(max=280.dp).verticalScroll(rememberScrollState())) {
            results.forEach { hit ->
                Text("${hit.name} · ${hit.kind}",style=MaterialTheme.typography.titleSmall)
                Note("${hit.path} · ${hit.line}")
                Row {
                    TextButton({access.jump?.invoke(hit.path,hit.line)},enabled=idle) { Text("Open") }
                    TextButton({report=lens.impact(setOf(hit.path))+"\nUses\n"+lens.links[hit.path].orEmpty().joinToString("\n")},enabled=idle) { Text("Impact") }
                    if (hit.kind !in setOf("file", "API", "table")) {
                        TextButton({ selectedQualified=null;selectedReference = hit.name }, enabled=idle) { Text("References") }
                    }
                }
            }
        }
    }
    if(qualifiedMatches.isNotEmpty()) {
        SectionHeading("Qualified Java / Kotlin declarations")
        Note("Bounded saved top-level declarations. Explicit import targets are resolved only when unique; token usage remains a candidate without compiler or language server context.")
        Column(Modifier.fillMaxWidth().heightIn(max=240.dp).verticalScroll(rememberScrollState())) {
            qualifiedMatches.forEach { symbol ->
                Text(symbol.qualified+" · "+symbol.kind,style=MaterialTheme.typography.titleSmall)
                Note(symbol.path+":"+symbol.line)
                Row {
                    TextButton({access.jump?.invoke(symbol.path,symbol.line)},enabled=idle && access.jump!=null) { Text("Open declaration") }
                    TextButton({ selectedReference=null;selectedQualified=symbol },enabled=idle) { Text("Qualified references") }
                }
            }
        }
    }
    if(selectedQualified!=null && qualifiedReferences==null)Note("Finding qualified reference candidates…")
    qualifiedReferences?.let { (symbol,items) ->
        SectionHeading("Qualified references · "+symbol.qualified)
        TextButton({selectedQualified=null;qualifiedReferences=null}) { Text("Close qualified references") }
        if(items.ambiguous)Note("Multiple saved declarations have this qualified name. No import resolution guessed.")
        Column(Modifier.fillMaxWidth().heightIn(max=240.dp).verticalScroll(rememberScrollState())) {
            items.hits.forEach { hit ->
                TextButton({access.jump?.invoke(hit.path,hit.line)},enabled=idle && access.jump!=null) {
                    Text(hit.label+" · "+hit.path+":"+hit.line+":"+hit.column)
                }
            }
            if(items.truncated)Note("Showing bounded results; additional candidates may exist.")
        }
    }
    if (selectedReference != null && inspectedSymbol == null) Note("Finding saved source occurrences…")
    inspectedSymbol?.let { (name, hits) ->
        SectionHeading("Occurrences of " + name)
        Note("Exact token matches in saved Java, Kotlin and JavaScript/TypeScript sources. Matches are not scope-resolved. Comments and quoted text are skipped.")
        TextButton({ selectedReference = null; inspectedSymbol = null }) { Text("Close occurrences") }
        if (hits.occurrences.isEmpty()) Note("No indexed occurrences.")
        Column(Modifier.fillMaxWidth().heightIn(max=240.dp).verticalScroll(rememberScrollState())) {
            hits.occurrences.forEach { item ->
                TextButton({ access.jump?.invoke(item.path, item.line) }, enabled=idle && access.jump != null) {
                    Text(item.kind.label + " · " + item.path + ":" + item.line + ":" + item.column)
                }
            }
            if (hits.truncated) Note("Showing the first 100 matches.")
        }
    }
    } // focused saved-source map
    if(focus==null||focus==WorkbenchFeature.FORGE){
    SectionHeading("Feature builder")
    input("feature","What should change?",3500,lines=4)
    input("criteria","How will you verify it?",1600,lines=3)
    button("Prepare coordinated mission",get("feature").isNotBlank() && run.mission?.let { it.phase!=MissionPhase.DONE }!=true) {
        run.goal = get("feature")+"\nCoordinate dependent tasks for the UI, service, data layer and regression tests as applicable. Preserve existing APIs."
        run.missionSpec=run.missionSpec.copy(criteria=get("criteria"))
        open(StudioPage.AUTO)
    }
    Note("Review the target and start the mission in Develop. Resume or discard any paused mission first.")
    }
    if(focus==null||focus==WorkbenchFeature.GUARDIAN){
    SectionHeading("Architecture guardian")
    LaunchedEffect(Unit) { set("rules",cfg["rules"] ?: DEFAULT_LAYERS); set("guard",cfg["guard"].orEmpty()) }
    input("rules","Forbidden references · one path pair per line",1500,lines=5)
    flag("guard","Return new violations to the mission planner before edits")
    task("Save rules and scan") {
        val rules = get("rules")
        val findings = withContext(Dispatchers.Default) { ProjectLens(readSources()).violations(rules) }
        configureBench(mapOf("rules" to rules,"guard" to get("guard")))
        findings.joinToString("\n").ifBlank { "No matching violations" }
    }
    }
}

@Composable
private fun Bench.buildPage(open:(StudioPage)->Unit,focus:WorkbenchFeature?=null) {
    var profile by remember { mutableStateOf(DevProfile.entries.firstOrNull { it.name==cfg["profile"] } ?: DevProfile.NATIVE) }
    val keys = listOf("jdk","sdk","gradle","node","python","compile","verify","output")
    fun loadProfile(p:DevProfile) {
        profile=p
        set("advanced", if (keys.take(5).any { !cfg[p.name+"."+it].isNullOrBlank() }) "on" else "off")
        keys.forEach { k ->
            set(k,cfg[p.name+"."+k] ?: when(k) {
                "compile" -> p.compile
                "verify" -> p.verify
                "output" -> p.output
                else -> ""
            })
        }
    }
    LaunchedEffect(Unit) { loadProfile(profile) }
    if(focus==WorkbenchFeature.RESOURCES){pocketResourcePanel();return}
    var showProfile by remember(focus){mutableStateOf(focus==null||focus==WorkbenchFeature.RUNTIME)}
    if(focus==null)pocketResourcePanel()
    if(focus==WorkbenchFeature.ENGINE||focus==WorkbenchFeature.WORKERS){
        Note("Using ${profile.title}. Review the build profile before running tools.")
        OutlinedButton({showProfile=!showProfile},enabled=idle){
            Text(if(showProfile)"Hide build profile" else "Edit build profile")
        }
    }
    if(showProfile){
    SectionHeading("Development profile")
    choices(DevProfile.entries.map { it.title },profile.title) { title -> loadProfile(DevProfile.entries.first { it.title==title }) }
    Note(profile.tools+" · "+profile.roles)
    task("Detect and select available runtime") {
        val files=withContext(Dispatchers.IO){projectSources(storage)}
        val candidates=detectRuntimeCandidates(files)
        val candidate=candidates.singleOrNull()
        if(candidate==null)runtimeSelectionReport(candidates,emptySet()) else {
            val requirements=runtimeRequirements(candidate,files)
            val paths=keys.take(5).associateWith { cfg[candidate.profile.name+"."+it].orEmpty() }
            val result=command(envScript(paths)+runtimeVersionProbe(requirements),privateOutput=true)
            check(result.ok) { "Runtime version probe did not complete." }
            val observed=observedRuntimeVersions(result.text)
            val compatibility=assessRuntime(requirements,observed)
            if(compatibility.compatible)loadProfile(candidate.profile)
            buildString {
                appendLine(candidate.profile.title+" · "+candidate.evidence)
                appendLine("Observed: "+observed.versions.toSortedMap().entries.joinToString{it.key+" "+it.value})
                compatibility.details.forEach{appendLine(it)}
                appendLine(if(compatibility.compatible)"Compatible profile draft selected. Review commands and apply explicitly." else "Manual selection required; no draft switched.")
                appendLine("No tool installed or build performed.")
            }
        }
    }
    Note("Apply sets commands, adds matching skills and enables configured worker routing with approval. Set up team roles in Agents. Android, Node and Python missions use their own check commands.")
    input("compile","Build command",1800,lines=3)
    input("verify","Test command",1800,lines=3)
    input("output","Expected file for recorded or worker builds")
    flag("advanced","Show local tool paths")
    if (get("advanced")=="on") {
        for (key in keys.take(5)) input(key,"$key home · absolute path")
    }
    task("Apply profile") {
        require(get("compile").isNotBlank() && get("verify").isNotBlank())
        val options = keys.associateWith { get(it) }
        envScript(options)
        checkedOutput(get("output"))
        configureBench(options + options.mapKeys { profile.name+"."+it.key } + ("profile" to profile.name))
        val pattern = Regex(profile.skills,RegexOption.IGNORE_CASE)
        val skills = shelf.installed.filter { it.skill!=null && pattern.containsMatchIn(it.name+" "+it.id) }
        shelf.setProjectSkills((shelf.skills+skills).map { it.id }.toSet())
        build=envScript(options)+get("compile")
        tests=envScript(options)+get("verify")
        missionSpec=MissionSpec(profile.target)
        autoRoute = configuredWorkers(prefs).isNotEmpty() && route.cli==null
        persist()
        "Saved ${profile.title} · ${skills.size} matching skills"
    }
    task("Create starter in empty project") {
        val starterRoot=projectRoot()
        val fs = storage as FileManagementSystem
        check(!dirty()) { "Save open drafts before generating a project" }
        val selectedProfile = profile
        val guard = withContext(Dispatchers.IO) { frameworkStarterGuard(fs, selectedProfile) }
            ?: error("Choose a new empty private project or an unchanged matching Android framework plan.")
        when(selectedProfile) {
            DevProfile.NATIVE -> {
                authorize(ChatTool.CREATE,"Create Kotlin starter and Gradle wrapper")
                withContext(Dispatchers.IO) { ProjectStarter.ANDROID.populate(fs,app.assets) }
                refresh(mapOf("app/build.gradle.kts" to com.astracode.connectors.ActivityKind.CREATED))
            }
            DevProfile.WEB -> makeFiles(webStarter)
            DevProfile.PYTHON -> makeFiles(backend(""))
            else -> {
                val cmd = if (selectedProfile==DevProfile.FLUTTER) "flutter create --project-name astrademo ." else
                    "npx @react-native-community/cli init AstraDemo --directory . --pm npm"
                val retained = if (guard.expected.isEmpty()) "" else
                    "\nThis folder contains only the original generated project plan and optional default ignore file. The generator may update the generated README or ignore file. No other file is approved for overwrite."
                check(gate.review("Generate from external tooling?",cmd+"\nDownloads and runs packages in this folder."+retained,"Generate"))
                check(!dirty() && selectedProfile == profile && projectRoot()==starterRoot && withContext(Dispatchers.IO){frameworkStarterGuard(fs,selectedProfile)}==guard) {
                    "Project or framework changed during approval; review again."
                }
                val response = commandOnline(envScript(data)+"test \"\$(pwd -P)\" = "+shellQuote(starterRoot.canonicalPath)+" || exit 29\n"+guard.shellPrelude()+cmd)
                require(response.ok) { response.text.takeLast(400) }
            }
        }
        "Created ${selectedProfile.title} starter"
    }
    task("Check installed versions") { command(envScript(data)+VERSION_CHECK).text }
    runtimeRecipePanel(profile) { recipe ->
        loadProfile(recipe.profile)
        set("compile",recipe.compile);set("verify",recipe.verify);set("output",recipe.output)
    }
    } // optional shared runtime profile
    if(focus==null||focus==WorkbenchFeature.ENGINE){
    pocketOfflineBuildPanel(keys.take(5).associateWith{get(it)})
    pocketToolchainPanel(keys.take(5).associateWith{get(it)}, { path->set("advanced","on");set("gradle",path) }, { path->set("advanced","on");set("sdk",path) })
    pocketLockPanel(keys.take(5).associateWith{get(it)})
    }
    if(focus==null||focus==WorkbenchFeature.RUNTIME){
        virtualDesktopPage()
        offlinePackPanel()
        isolatedLinuxPanel()
        sharedWheelPoolPanel { path -> loadProfile(DevProfile.PYTHON); set("advanced","on"); set("python",path) }
    }
    if(focus==null||focus==WorkbenchFeature.RUNTIME||focus==WorkbenchFeature.ENGINE)button("Open Develop") { open(StudioPage.AUTO) }
    if(focus==null||focus==WorkbenchFeature.ENGINE){
    verifiedBuildCachePanel(data)
    SectionHeading("Reproducible builds")
    Note("Record source, dependency, toolchain and artifact hashes. Reproduction checks inputs before running and compares the new output. A qualified build must write a fresh output file.")
    task("Run and record baseline") { recordedBuild(data,false) }
    task("Reproduce and compare") { recordedBuild(data,true) }
    task("View last baseline") { withContext(Dispatchers.IO) { JSONObject(records.read("build-record")).toString(2) } }
    task("Preview build provenance receipt") {
        val path = "astra-build-receipt.json"
        val json = withContext(Dispatchers.IO) {
            require(!storage.exists(path)) { "Preserve or rename the earlier receipt first." }
            buildProvenanceReceipt(records.read("build-record"))
        }
        reviewMode = null
        preview = listOf(Revision(path,null,json))
        "Review the unsigned local build receipt before saving. It records observed inputs, tools, command and output hash; no signing or upload."
    }
    task("Preview signed build provenance") {
        val root=projectRoot()
        val path="astra-build-provenance.dsse.json"
        val record=withContext(Dispatchers.IO){
            require(!storage.exists(path)){"Preserve or rename the existing provenance first."}
            records.read("build-record")
        }
        val subjects=provenanceSubjects(record)
        withContext(Dispatchers.IO){subjects.forEach{subject->
            require(freshFile(root,subject.path,0).inputStream().use{digestStream(it)}==subject.sha256){"Recorded artifact changed; rebuild before signing."}
        }}
        val statement=observedBuildStatement(record)
        check(gate.review("Sign local observed build provenance?",statement.take(16000)+(if(statement.length>16000)"\n[Excerpt; complete signed statement will appear in the review bundle.]" else "")+
            "\nA dedicated Android Keystore key signs the complete statement locally. Not the APK signing key; no upload, no independent builder or SLSA level claim.","Sign local receipt"))
        val json=withContext(Dispatchers.IO){
            subjects.forEach{subject->require(freshFile(root,subject.path,0).inputStream().use{digestStream(it)}==subject.sha256)}
            val key=deviceProvenanceKey()
            signObservedProvenance(statement,key.private,key.public).also{verifyObservedProvenance(it,provenanceKeyId(key.public))}
        }
        reviewMode=null;preview=listOf(Revision(path,null,json))
        "Signature verified against this installation's dedicated key. Review signed DSSE bundle before saving."
    }
    task("Verify saved signed provenance") {
        val root=projectRoot()
        val result=withContext(Dispatchers.IO){
            val raw=requireNotNull(projectText(storage,"astra-build-provenance.dsse.json"))
            val verified=verifyObservedProvenance(raw)
            val localFingerprint=existingDeviceProvenanceFingerprint()
            verified.subjects.forEach{subject->
                require(freshFile(root,subject.path,0).inputStream().use{digestStream(it)}==subject.sha256){"Subject digest mismatch: "+subject.path}
            }
            verified to (verified.fingerprint==localFingerprint)
        }
        "Signature and "+result.first.subjects.size+" current artifact hashes verified. Fingerprint "+result.first.fingerprint+
            if(result.second)" · matches this installation's key." else " · different installation's key; compare an independently trusted fingerprint."
    }
    }
    if(focus==null||focus==WorkbenchFeature.WORKERS){
    hybridQueuePage(profile,data)
    remoteDevelopmentPage()
    SectionHeading("Container and SSH worker")
    Note("Use a trusted SSH host with key authentication and a known host key. Leave the host blank for a local container runtime. Specify an image with sh and tar for isolation. Configure commands for that host.")
    LaunchedEffect(Unit) { listOf("host","image","engine").forEach { set(it,cfg[it].orEmpty()) } }
    input("host","SSH host or user@host")
    input("image","Container image or digest")
    choices(listOf("podman","docker"),get("engine").ifBlank { "podman" }) { set("engine",it) }
    Note("Hybrid build checks the selected profile locally. If a tool is missing, review the transfer to your worker. Successful local builds update the baseline.")
    task("Hybrid build and test") { hybridBuild(profile,data+("engine" to get("engine").ifBlank { "podman" })) }
    task("Review and run worker") {
        val options = mapOf("host" to get("host"),"image" to get("image"),"engine" to get("engine").ifBlank { "podman" })
        configureBench(options)
        runWorker(data+options)
    }
    Note("Returned files are saved under build/astracode after remote/local digest agreement. Selected snapshot hashes and observed remote versions become a build record. Projects with required binary assets need separate staging.")
    }
}

internal val webStarter = mapOf(
    "package.json" to """{"name":"astra-web","version":"1.0.0","private":true,"scripts":{"build":"node build.js","test":"node --test","start":"node server.js"}}""",
    "package-lock.json" to """{"name":"astra-web","version":"1.0.0","lockfileVersion":3,"packages":{"":{"name":"astra-web","version":"1.0.0"}}}""",
    "index.html" to """<!doctype html><meta name="viewport" content="width=device-width"><h1>Inventory</h1><output></output><script>fetch('/items').then(r=>r.json()).then(x=>document.querySelector('output').textContent=x.length)</script>""",
    "build.js" to """const fs=require('node:fs'); fs.mkdirSync('dist',{recursive:true}); fs.copyFileSync('index.html','dist/index.html')""",
    "server.js" to """const http=require('node:http'),fs=require('node:fs')
const server=http.createServer((req,res)=>{if(req.url==='/items'){res.setHeader('Content-Type','application/json');res.end('[]')}else res.end(fs.readFileSync('dist/index.html'))})
if(require.main===module)server.listen(8080,'127.0.0.1')
module.exports=server""",
    "server.test.js" to """const test=require('node:test'),assert=require('node:assert/strict'),server=require('./server')
test('items',async t=>{server.listen(0,'127.0.0.1');await require('node:events').once(server,'listening');t.after(()=>server.close());const r=await fetch('http://127.0.0.1:'+server.address().port+'/items');assert.deepEqual(await r.json(),[])})"""
)
