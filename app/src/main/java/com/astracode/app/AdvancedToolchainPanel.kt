package com.astracode.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*
import java.io.File
import java.nio.file.Files

@Composable
internal fun Bench.advancedToolchainPanel(){
    val context=LocalContext.current
    val tabs=listOf("Packages","Graph","Versions","Journal","Verify","Rollback","Archive & reuse","Compatibility")
    var tab by remember(run.workspace){mutableStateOf("Packages")}
    var stagedGradle by remember(run.workspace){mutableStateOf("")}
    var stagedSdk by remember(run.workspace){mutableStateOf("")}
    var stagedPython by remember(run.workspace){mutableStateOf("")}
    var previousGradle by remember(run.workspace){mutableStateOf("")}
    var knownGradles by remember(run.workspace){mutableStateOf<List<PocketGradleDistribution>>(emptyList())}
    LaunchedEffect(context,run.workspace){
        ToolTransfers.initialize(context)
        previousGradle=withContext(Dispatchers.IO){runCatching{run.records.read("advanced-tool-selection")["previous-gradle"].orEmpty()}.getOrDefault("")}
    }
    Column(Modifier.fillMaxWidth().glass(radius=10).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Icon(Icons.Outlined.Build,null,Modifier.size(32.dp),tint=MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)){
                Text("AstraToolchain",style=MaterialTheme.typography.titleLarge)
                Note("Local package managers · verified downloads · version profiles")
            }
        }
        Note("Use authenticated APT, compatible cached Gradle/SDK archives, and hash-pinned Python wheel environments. Optional online acquisition is review-gated. Installed compatible tools and prepared caches remain usable offline.")
        if(AstraOfflineNetwork.enabled)Note("AstraOffline enabled · acquisition blocked; local checks and cached imports remain.")
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
        tabs.forEach{value->FilterChip(tab==value,{tab=value},{Text(value)},enabled=idle,
            modifier=Modifier.testTag("advanced-toolchain-"+value.substringBefore(' ').lowercase()))}
    }
    when(tab){
        "Packages"->advancedPackagesPanel()
        "Graph"->advancedDependencyGraphPanel()
        "Versions"->advancedPackageVersionsPanel()
        "Journal"->advancedInstallJournal()
        "Verify"->advancedArchiveVerifyPanel()
        "Rollback"->{
            SectionHeading("Retained local Gradle distributions")
            Note("Safe rollback means selecting a retained, runnable Gradle home for Pocket Android offline builds, not downgrading the shared APT database or changing Gradle wrapper requirements. Its actual version must pass a probe. Restore a compatible project/wrapper if necessary and use readiness/build tests.")
            task("Inspect retained Gradle tool versions"){
                val home=withContext(Dispatchers.IO){pocketPrivateDirectory(app.filesDir.canonicalFile,"terminal/home",true)}
                knownGradles=withContext(Dispatchers.IO){pocketGradleDistributions(home)}
                knownGradles.size.toString()+" local distribution candidate(s). Actual runtime version not yet proven."
            }
            knownGradles.forEach{item->
                Column(Modifier.fillMaxWidth().glass(radius=8).padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        ToolIcon("Gradle")
                        Column(Modifier.weight(1f)){Text("Gradle "+item.version);Note(item.source)}
                        if(cfg["NATIVE.gradle"]==item.home.absolutePath)Text("Selected",color=MaterialTheme.colorScheme.primary)
                    }
                    Note(item.home.absolutePath)
                    OutlinedButton({stagedGradle=item.home.absolutePath},enabled=idle){Text("Stage this retained version")}
                }
            }
            if(previousGradle.isNotBlank()){
                Note("Previous profile selection: "+previousGradle)
                OutlinedButton({stagedGradle=previousGradle},enabled=idle){Text("Stage previous Gradle selection")}
            }
        }
        "Archive & reuse"->{
            val settings=listOf("jdk","sdk","gradle","node","python").associateWith{key->cfg["NATIVE."+key]?:cfg[key].orEmpty()}
            pocketToolchainPanel(settings,{stagedGradle=it},{stagedSdk=it})
            advancedSdkImportPanel()
            offlinePackPanel()
            sharedWheelPoolPanel { stagedPython=it }
            Note("Compatible Python projects share one immutable verified wheel inventory, then get separate fresh local venvs. Gradle's own content-keyed caches remain untouched; do not delete, hard-link or deduplicate live package-manager files by matching filenames.")
        }
        "Compatibility"->advancedCompatibilityMatrix()
    }
    if(stagedGradle.isNotBlank()||stagedSdk.isNotBlank()||stagedPython.isNotBlank()){
        Column(Modifier.fillMaxWidth().glass(radius=8).padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("Reviewed project tool profile draft",style=MaterialTheme.typography.titleMedium)
            if(stagedGradle.isNotBlank())Note("Gradle · "+stagedGradle)
            if(stagedSdk.isNotBlank())Note("SDK · "+stagedSdk)
            if(stagedPython.isNotBlank())Note("Python · "+stagedPython)
            Note("Applies to named project profile paths. Pocket builds use these configured paths when the matching profile is selected. Custom commands and wrappers are not automatically rewritten.")
            task("Review and apply selected local tool paths",ToolTransfers.canStart()){
                val gradlePath=stagedGradle;val sdkPath=stagedSdk;val pythonPath=stagedPython
                val home=withContext(Dispatchers.IO){pocketPrivateDirectory(app.filesDir.canonicalFile,"terminal/home",true)}
                val gradle=if(gradlePath.isNotBlank())withContext(Dispatchers.IO){
                    requireNotNull(pocketGradleDistributions(home).singleOrNull{it.home.absolutePath==gradlePath}){"Selected distribution no longer present in supported local cache."}
                }else null
                if(sdkPath.isNotBlank())withContext(Dispatchers.IO){
                    val exact=pocketPrivateDirectory(home,"android-sdk",false)
                    require(exact.isDirectory&&sdkPath==exact.absolutePath){"Selected private SDK home unavailable."}
                }
                if(pythonPath.isNotBlank())require(cfg["sharedPythonEnvironment"]==pythonPath){"Python environment must come from reviewed verified pool."}
                val update=buildMap{
                    if(gradle!=null)put("NATIVE.gradle",gradlePath)
                    if(sdkPath.isNotBlank())put("NATIVE.sdk",sdkPath)
                    if(pythonPath.isNotBlank())put("PYTHON.python",pythonPath)
                    val active=benchSettings["profile"]?:DevProfile.NATIVE.name
                    if(active==DevProfile.NATIVE.name){
                        if(gradle!=null)put("gradle",gradlePath)
                        if(sdkPath.isNotBlank())put("sdk",sdkPath)
                    }
                    if(active==DevProfile.PYTHON.name&&pythonPath.isNotBlank())put("python",pythonPath)
                }
                check(update.isNotEmpty())
                val previous=benchSettings["NATIVE.gradle"].orEmpty()
                check(gate.review("Verify and update local project tool paths?",update.toSortedMap().entries.joinToString("\n"){it.key+" = "+it.value}+
                    "\nProbes the selected local Gradle/Python executable first when applicable. No global package downgrade or removal, no wrapper edits. Use from named native/Python profile and run actual offline readiness/build afterward.","Verify and set profile"))
                if(gradle!=null){
                    val settings=listOf("jdk","sdk","gradle","node","python").associateWith{key->benchSettings["NATIVE."+key].orEmpty()}+("gradle" to gradlePath)
                    val result=command(envScript(settings)+advancedGradleVersionProbe(gradle),privateOutput=true)
                    require(result.ok&&advancedObservedGradle(result.text,gradle.version)){"Selected Gradle did not report its expected version."}
                }
                if(pythonPath.isNotBlank()){
                    val result=command(envScript(mapOf("python" to pythonPath))+shellQuote(pythonPath+"/bin/python")+" --version",privateOutput=true)
                    require(result.ok&&Regex("Python [0-9]+\\.[0-9]+").containsMatchIn(result.text)){"Selected Python runtime did not report its version."}
                }
                val previousAvailable=if(gradlePath!=previous&&previous.isNotBlank())withContext(Dispatchers.IO){pocketGradleDistributions(home).any{it.home.absolutePath==previous}}else false
                configureBench(update)
                if(previousAvailable){
                    withContext(Dispatchers.IO){records.save("advanced-tool-selection",mapOf("previous-gradle" to previous))}
                    previousGradle=previous
                }
                stagedGradle="";stagedSdk="";stagedPython=""
                "Saved verified selected tool profile paths. Actual project compatibility still needs an offline readiness check and build."
            }
            TextButton({stagedGradle="";stagedSdk="";stagedPython=""},enabled=idle){Text("Discard tool profile draft")}
        }
    }
}
@Composable
private fun Bench.advancedPackagesPanel(){
    val context=LocalContext.current
    var packageName by remember{mutableStateOf("git")}
    var pendingSpec by remember{mutableStateOf<ToolTransferSpec?>(null)}
    var installNotice by remember{mutableStateOf("")}
    SectionHeading("Authenticated APT catalog")
    val direct=run.latest?.invoke()?.developer==true
    val installToolEnabled=ChatTool.INSTALL in run.enabled()
    val offline=AstraOfflineNetwork.enabled
    val allowed=direct&&installToolEnabled&&!offline
    Note("Native package downloads require compatible direct AstraCode runtime and installation tool access. Acquisition is verified by the configured signed APT repository; install uses authenticated cache without downloading or removing packages. Installed package scripts run with local app access. Existing offline packs are under Archive & reuse.")
    if(!direct)Note("Online native packages need the owner-signed AstraCode Direct Release APK in the primary Android profile. Standard/preview installations can still use bundled commands and compatible cached archives.")
    else if(!installToolEnabled)Note("The project Install packages tool is disabled. Enable it in Chat tools, or use the explicitly reviewed manual install in the Toolchains screen.")
    else if(offline)Note("AstraOffline blocks new acquisition. Reconnect explicitly in Settings before installing.")
    else if(ToolTransfers.state?.recoveryRequired==true)Note("Inspect the previous native package state below before another APT installation.")
    else if(!ToolTransfers.canStartApt())Note("Finish, resume or cancel the current transfer first.")
    if(installNotice.isNotBlank())Note(installNotice)
    ManagedToolTransferPanel()
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        ToolIcon(packageName)
        OutlinedTextField(packageName,{packageName=it.trim().take(66)},Modifier.weight(1f),label={Text("APT package name")},enabled=idle,singleLine=true)
        Button({pendingSpec=ToolTransferSpec.apt(listOf(packageName))},enabled=idle&&allowed&&ToolTransfers.canStartApt()&&ToolTransferSpec.validPackage(packageName)){Text("Install")}
    }
    PhoneRuntime.packages.filter{it.packages !in setOf("tur-repo","android-sdk")}.forEach{group->
        Row(Modifier.fillMaxWidth().glass(radius=8).padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            ToolIcon(group.label);Column(Modifier.weight(1f)){Text(group.label);Note(group.packages)}
            IconButton({pendingSpec=ToolTransferSpec.apt(group.packages.split(' '))},enabled=idle&&allowed&&ToolTransfers.canStartApt()){Icon(Icons.Outlined.Download,"Download "+group.label)}
        }
    }
    pendingSpec?.let{spec->AlertDialog(onDismissRequest={pendingSpec=null},title={Text("Install "+spec.label+"?")},
        text={Column{
            Note("Exact selected packages: "+spec.packages.joinToString(", "))
            Note("Acquire authenticated packages and dependencies from configured repository. Pause or cancel only acquisition; installation itself cannot pause safely. No forced downgrade or removal.")
            if("tur-repo" in spec.packages)Note("This adds the Termux community repository source.")
        }},
        confirmButton={TextButton({
            pendingSpec=null
            installNotice=if(ChatTool.INSTALL in run.enabled()&&run.latest?.invoke()?.developer==true&&ToolTransfers.start(context,spec))""
                else "Installation not started. Check the installation tool, runtime, AstraOffline and earlier transfer before reviewing again."
        }){Text("Review accepted · install")}},
        dismissButton={TextButton({pendingSpec=null}){Text("Cancel")}})}
}
@Composable
private fun Bench.advancedDependencyGraphPanel(){
    var path by remember{mutableStateOf("package-lock.json")}
    var npm by remember(run.workspace){mutableStateOf<AdvancedDependencyGraph?>(null)}
    var selected by remember(run.workspace){mutableStateOf<String?>(null)}
    var filter by remember{mutableStateOf("")}
    var module by remember{mutableStateOf("app")}
    var config by remember{mutableStateOf("releaseRuntimeClasspath")}
    var gradle by remember(run.workspace){mutableStateOf<GradleResolvedInventory?>(null)}
    SectionHeading("Dependency graph explorer")
    Note("Inspect direct and transitive resolution represented in an npm lockfile v2/v3 (standard packages only) or actual cached Gradle configuration report. This shows dependency relationships, not code or artifact integrity.")
    OutlinedTextField(path,{path=it.take(180)},Modifier.fillMaxWidth(),label={Text("Saved npm package-lock JSON")},enabled=idle)
    task("Read npm direct/transitive graph"){
        require(ChatTool.READ in enabled())
        val raw=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path)){"Saved supported lockfile unavailable."}}
        npm=withContext(Dispatchers.Default){advancedNpmGraph(raw)};gradle=null;selected=null
        val value=requireNotNull(npm)
        "Read "+value.nodes.size+" package entries, "+value.edges.size+" edges, "+value.edges.count{it.to==null}+" unresolved or optional missing links."
    }
    OutlinedTextField(module,{module=it.take(60)},Modifier.fillMaxWidth(),label={Text("Gradle module")},enabled=idle,singleLine=true)
    OutlinedTextField(config,{config=it.take(80)},Modifier.fillMaxWidth(),label={Text("Gradle configuration")},enabled=idle,singleLine=true)
    task("Review & resolve local Gradle graph"){
        require(ChatTool.READ in enabled());val before=withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}
        val script=envScript(benchSettings)+resolvedSbomCommand(module,config,false)
        check(gate.review("Resolve one local Gradle configuration?",script+
            "\nUses already installed Gradle directly (never downloading wrapper) and offline Gradle dependency resolution. Trusted project build scripts may execute ordinary code; device airplane mode is the stronger network boundary.","Run offline dependency report"))
        val result=command(script,privateOutput=true);require(result.ok){"Local Gradle report unavailable."}
        val observed=withContext(Dispatchers.Default){parseResolvedGradleInventory(result.text,module,config)}
        require(before==withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}){"Source changed while resolving dependencies."}
        gradle=observed;npm=null;selected=null
        "Observed "+observed.components.size+" resolved components · "+observed.edges.values.sumOf{it.size}+" dependency links in this configuration."
    }
    val npmValue=npm;val gradleValue=gradle
    if(npmValue==null&&gradleValue==null)return
    OutlinedTextField(filter,{filter=it.take(80)},Modifier.fillMaxWidth(),label={Text("Find dependency")},enabled=idle)
    if(npmValue!=null){
        Note("Direct "+npmValue.nodes.count{it.direct}+" · transitive "+npmValue.nodes.count{!it.direct}+" · unresolved/optional "+npmValue.edges.count{it.to==null})
        npmValue.nodes.filter{it.name.contains(filter,true)||it.location.contains(filter,true)}.take(100).forEach{node->
            Surface(onClick={selected=node.location},modifier=Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceContainerHigh){
                Row(Modifier.padding(10.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    Icon(Icons.Outlined.AccountTree,null,tint=MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)){Text(node.name+" · "+node.version);Note(if(node.direct)"Direct"else"Transitive / lock entry")}
                    Text(npmValue.edges.count{it.from==node.location}.toString()+" links")
                }
            }
            if(selected==node.location){
                Note(node.location)
                npmValue.edges.filter{it.from==node.location||it.to==node.location}.take(80).forEach{edge->
                    Note((if(edge.from==node.location)"↳ "else"↰ from ")+(if(edge.from==node.location)edge.name else edge.from.ifBlank{"project"})+" · "+edge.constraint+
                        (if(edge.to==null)" · unresolved/absent"else" → "+edge.to)+(if(edge.optional)" · optional/peer"else""))
                }
            }
        }
    }else if(gradleValue!=null){
        val direct=gradleValue.edges[gradleValue.rootRef].orEmpty()
        Note("Direct "+direct.size+" · total "+gradleValue.components.size+" · omitted version constraints "+gradleValue.constraints)
        gradleValue.components.filter{it.ref.contains(filter,true)}.take(100).forEach{node->
            Surface(onClick={selected=node.ref},modifier=Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceContainerHigh){
                Row(Modifier.padding(10.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    Icon(Icons.Outlined.AccountTree,null,tint=MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)){Text(listOfNotNull(node.group,node.name,node.version).joinToString(":"));Note(if(node.ref in direct)"Direct"else"Transitive")}
                    Text(gradleValue.edges[node.ref].orEmpty().size.toString()+" links")
                }
            }
            if(selected==node.ref){
                gradleValue.edges[node.ref].orEmpty().take(60).forEach{Note("↳ "+it)}
                gradleValue.edges.entries.filter{node.ref in it.value}.take(60).forEach{Note("↰ "+it.key)}
            }
        }
    }
    Note("Visual list bounded at 100 matching nodes; filter to inspect additional entries.")
}
@Composable
private fun Bench.advancedPackageVersionsPanel(){
    var name by remember{mutableStateOf("gradle")}
    var left by remember{mutableStateOf("1.0")}
    var right by remember{mutableStateOf("2.0")}
    var order by remember{mutableStateOf("")}
    SectionHeading("Locally available package versions")
    Note("APT policy and installed metadata are read from existing cache/database without refreshing or installing anything. Compare exact Debian version strings using the package manager's own ordering (epochs, revisions and tilde).")
    OutlinedTextField(name,{name=it.trim().take(66)},Modifier.fillMaxWidth(),label={Text("APT package")},enabled=idle)
    task("Review local installed/candidate versions",ToolTransferSpec.validPackage(name)){
        val script=advancedAptInspect(name)
        check(gate.review("Inspect cached package versions?",script+"\nNo install or refresh.","Inspect"))
        val result=command(script,privateOutput=true);check(result.ok){"Compatible local APT cache unavailable."}
        result.text.take(12000)
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        OutlinedTextField(left,{left=it.take(100);order=""},Modifier.weight(1f),label={Text("Version A")},enabled=idle)
        OutlinedTextField(right,{right=it.take(100);order=""},Modifier.weight(1f),label={Text("Version B")},enabled=idle)
    }
    task("Compare Debian versions"){
        val script=advancedAptCompare(left,right)
        val result=command(script,privateOutput=true);check(result.ok){"Local dpkg rejected versions or is unavailable."}
        order=requireNotNull(result.text.lineSequence().singleOrNull{it.startsWith("ASTRA_VERSION_ORDER:")}).substringAfter(':')
        "Version A is "+order+" compared with Version B."
    }
    if(order.isNotBlank())Surface(modifier=Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.primaryContainer,shape=MaterialTheme.shapes.medium){
        Text(left+" "+when(order){"older"->"<";"newer"->">";else->"="}+" "+right,Modifier.padding(14.dp),style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.onPrimaryContainer)
    }
}
@Composable
private fun Bench.advancedInstallJournal(){
    SectionHeading("Persistent tool installation journal")
    Note("Last 40 actual managed APT and pinned SDK phase transitions, including completed, failed, paused and interrupted-resume events. No package command output, private archive data or credentials recorded.")
    ManagedToolTransferPanel()
    val journal=ToolTransfers.journal
    if(journal.isEmpty())Note("No managed tool transfers recorded yet.")
    journal.forEach{entry->
        Row(Modifier.fillMaxWidth().glass(radius=8).padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            ToolIcon(entry.label)
            Column(Modifier.weight(1f)){
                Text(entry.label,style=MaterialTheme.typography.titleSmall)
                Note(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(entry.at))+" · "+entry.elapsedMillis/1000+" s")
                if(entry.detail.isNotBlank())Note(entry.detail)
            }
            Text(entry.phase.label,color=if(entry.phase==ToolTransferPhase.FAILED)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
    }
}
@Composable
private fun Bench.advancedArchiveVerifyPanel(){
    var picked by remember{mutableStateOf<Uri?>(null)}
    var sha by remember{mutableStateOf("")}
    var observed by remember{mutableStateOf<Pair<Long,String>?>(null)}
    val choose=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){picked=it;observed=null}
    SectionHeading("Archive integrity verifier")
    Note("Compare a chosen local archive against an independently trusted SHA-256 (up to 384 MiB). The checksum verifies exact bytes, not publisher identity. Signed APT verification and pinned Google SDK checks remain in their supported managers. In AstraOffline choose a known local Android document provider; other document providers may need internet and are blocked.")
    OutlinedButton({choose.launch(arrayOf("*/*"))},enabled=idle){Text(if(picked==null)"Choose local archive"else"Change selected archive")}
    OutlinedTextField(sha,{sha=it.lowercase().trim().take(64);observed=null},Modifier.fillMaxWidth(),label={Text("Expected independent SHA-256")},enabled=idle)
    task("Verify selected archive",picked!=null&&sha.matches(Regex("[a-f0-9]{64}"))){
        val uri=requireNotNull(picked);val expected=sha
        observed=guardedDevelopmentArchiveRead(uri){runInterruptible(Dispatchers.IO){requireNotNull(app.contentResolver.openInputStream(uri)).use{advancedArchiveDigest(it)}}}
        val result=requireNotNull(observed)
        if(result.second==expected)"MATCH · exact selected archive bytes verified." else "MISMATCH · do not install this archive."
    }
    observed?.let{value->
        Surface(modifier=Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.medium,color=if(value.second==sha)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer){
            Column(Modifier.padding(12.dp)){Text(if(value.second==sha)"MATCH"else"MISMATCH",style=MaterialTheme.typography.titleLarge);Note(value.first.toString()+" bytes")
                SelectionContainer{Text(value.second)}}
        }
    }
}
@Composable
private fun Bench.advancedSdkImportPanel(){
    var uri by remember{mutableStateOf<Uri?>(null)}
    var component by remember{mutableStateOf(pocketSdkComponents.first())}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri=it}
    SectionHeading("Import pinned SDK archive offline")
    Note("Choose an archive for one of the known Google SDK components. The exact pinned SHA-256 must match; imported archive is staged and never replaces a differing cached file. Restore to SDK home afterward via the existing reviewed manager. With AstraOffline, only known built-in local document providers are readable.")
    choices(pocketSdkComponents.map{it.destination},component.destination){destination->component=pocketSdkComponents.single{it.destination==destination};uri=null}
    OutlinedButton({pick.launch(arrayOf("application/zip","application/octet-stream","*/*"))},enabled=idle){Text(if(uri==null)"Choose local SDK ZIP"else"Change SDK ZIP")}
    task("Review and import exact pinned SDK ZIP",uri!=null&&ToolTransfers.canStart()){
        val exact=component;val source=requireNotNull(uri)
        val temp=withContext(Dispatchers.IO){Files.createTempFile(app.cacheDir.canonicalFile.toPath(),"astra-sdk-import-",".zip").toFile()}
        try{
            val count=guardedDevelopmentArchiveRead(source){runInterruptible(Dispatchers.IO){requireNotNull(app.contentResolver.openInputStream(source)).use{copyPocketToolArchive(it,temp)}}}
            require(runInterruptible(Dispatchers.IO){temp.inputStream().use{advancedArchiveDigest(it).second}}==exact.sha){"Selected SDK archive fails exact pinned checksum."}
            check(gate.review("Import verified SDK ZIP to local cache?",exact.archiveName+"\n"+count+" bytes · "+exact.sha+
                "\nThis Google SDK archive requires acceptance of applicable SDK license. No network or existing different archive overwritten.","Accept license and cache"))
            require(ToolTransfers.canStart()){"Another tool transfer is active."}
            val home=withContext(Dispatchers.IO){pocketPrivateDirectory(app.filesDir.canonicalFile,"terminal/home",true)}
            val result=runInterruptible(Dispatchers.IO){advancedImportPinnedSdk(home,exact,temp)}
            uri=null
            "Pinned SDK archive cached: "+result.name+". Use Local compiler & SDK manager → Restore cached component to install."
        }finally{withContext(NonCancellable+Dispatchers.IO){temp.delete()}}
    }
    Note("Previously verified APT offline packs and compatible Gradle ZIP imports remain available in their managers above.")
}
@Composable
private fun Bench.advancedCompatibilityMatrix(){
    var candidates by remember(run.workspace){mutableStateOf<List<RuntimeCandidate>>(emptyList())}
    var candidate by remember(run.workspace){mutableStateOf<RuntimeCandidate?>(null)}
    var observed by remember(run.workspace){mutableStateOf<RuntimeObservations?>(null)}
    var requirements by remember(run.workspace){mutableStateOf<RuntimeRequirements?>(null)}
    var assessment by remember(run.workspace){mutableStateOf<RuntimeCompatibility?>(null)}
    var gradleCheck by remember(run.workspace){mutableStateOf<Pair<Boolean,String>?>(null)}
    SectionHeading("Observed toolchain compatibility")
    Note("Compare supported declared runtime/version constraints, Java/Javac compatibility, Android SDK file presence and wrapper markers against actual local probes. Flutter auto-updating CLI is not probed here. No compiler compatibility guarantee; build/test remains decisive.")
    task("Detect project runtime candidates"){
        require(ChatTool.READ in enabled())
        val files=withContext(Dispatchers.IO){projectSources(storage)}
        candidates=withContext(Dispatchers.Default){detectRuntimeCandidates(files)}
        candidate=candidates.singleOrNull();requirements=null;observed=null;assessment=null;gradleCheck=null
        "Detected "+candidates.size+" supported runtime candidate(s)."
    }
    candidates.forEach{item->
        FilterChip(candidate==item,{candidate=item;requirements=null;observed=null;assessment=null;gradleCheck=null},{Text(item.profile.title)},enabled=idle)
        if(candidate==item)Note(item.evidence)
    }
    task("Probe selected runtime compatibility",candidate!=null){
        val item=requireNotNull(candidate)
        val files=withContext(Dispatchers.IO){projectSources(storage)}
        require(item in detectRuntimeCandidates(files)){"Project runtime markers changed; detect again."}
        val req=withContext(Dispatchers.Default){runtimeRequirements(item,files)}
        val settings=listOf("jdk","sdk","gradle","node","python").associateWith{key->benchSettings[item.profile.name+"."+key].orEmpty()}
        val script=envScript(settings)+advancedCompatibilityProbe(req)
        val androidProfile=item.profile in setOf(DevProfile.NATIVE,DevProfile.REACT,DevProfile.FLUTTER)
        val expectedGradle=if(androidProfile){
            val wrapper=if(item.profile==DevProfile.NATIVE)"gradle/wrapper/gradle-wrapper.properties" else "android/gradle/wrapper/gradle-wrapper.properties"
            Regex("gradle-(\\d+(?:\\.\\d+){1,2})-(?:bin|all)\\.zip").findAll(files[wrapper].orEmpty()).map{it.groupValues[1]}.distinct().toList().singleOrNull()
        }else null
        val distribution=if(expectedGradle!=null)withContext(Dispatchers.IO){
            val home=pocketPrivateDirectory(app.filesDir.canonicalFile,"terminal/home",true)
            val known=pocketGradleDistributions(home)
            val selected=settings["gradle"].orEmpty()
            if(selected.isNotBlank())known.singleOrNull{it.home.absolutePath==selected&&it.version==expectedGradle}
            else known.filter{it.version==expectedGradle}.sortedBy{it.home.absolutePath}.firstOrNull()
        }else null
        val gradleScript=distribution?.let{envScript(settings)+advancedGradleVersionProbe(it)}
        check(gate.review("Probe installed compatibility?",script+
            (if(gradleScript!=null)"\nProbe this retained exact distribution:\n"+gradleScript else "")+
            "\nOnly installed version and file checks; no wrapper or dependency download. Flutter CLI omitted here.","Probe local runtime"))
        val result=command(script,privateOutput=true);check(result.ok){"Local probe unavailable."}
        val found=withContext(Dispatchers.Default){observedRuntimeVersions(result.text)}
        gradleCheck=if(androidProfile){
            if(gradleScript==null)false to "No supported selected/cached Gradle "+(expectedGradle?:"version")+"."
            else{
                val actual=command(gradleScript,privateOutput=true)
                val match=actual.ok&&advancedObservedGradle(actual.text,requireNotNull(expectedGradle))
                match to ("Requires exact "+expectedGradle+" · "+if(match)"observed local version"else"not verified")
            }
        }else null
        require(sourceFingerprint(files)==withContext(Dispatchers.IO){sourceFingerprint(projectSources(storage))}){"Project changed during compatibility probe; repeat check."}
        observed=found;requirements=req;assessment=assessRuntime(req,found)
        if(assessment?.compatible==true&&gradleCheck?.first!=false)"Observed supported requirements match. Verify actual build next." else "Some required tools/versions are missing, incompatible or not established."
    }
    val req=requirements;val found=observed;val verdict=assessment
    if(req!=null&&found!=null&&verdict!=null){
        req.candidate.required.sorted().forEach{tool->
            val version=found.versions[tool]
            val constraints=req.versions[tool].orEmpty()
            val present=tool in found.present
            val match=present&&if(tool.startsWith("sdk")||tool.endsWith("wrapper"))true else version!=null&&constraints.all{runtimeVersionMatches(version,it)==true}
            Row(Modifier.fillMaxWidth().glass(radius=8).padding(9.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text(tool);Note("Requires "+constraints.joinToString(" ").ifBlank{"installed"}+" · "+(version?.toString()?:if(present)"observed file/marker"else"not established"))}
                Text(if(match)"Observed match"else"Check",color=if(match)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        }
        gradleCheck?.let{check->Row(Modifier.fillMaxWidth().glass(radius=8).padding(9.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){Text("Gradle");Note(check.second)}
            Text(if(check.first)"Observed match"else"Check",color=if(check.first)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        }}
        verdict.details.forEach{Note(it)}
    }
}
