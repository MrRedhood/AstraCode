package com.astracode.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.BlueprintLabel
import com.astracode.ui.theme.glass

/**
 * A directory of real focused routes, rather than a second copy of each tool.
 * Stored category names remain compatible with the Operating Layer and legacy tools.
 */
internal enum class WorkbenchFeature(
    val id:String, val title:String, val purpose:String, val category:String,
    val system:AstraSystem, val icon:ImageVector, val scopeHint:String, val studio:StudioPage?=null
) {
    MIND("mind","AstraMind","Project knowledge, dependency graph and Digital Twin.","Project",AstraSystem.MIND,Icons.Outlined.AccountTree,"Project knowledge"),
    INTELLIGENCE("intelligence","Code Intelligence","Syntax, structure, local search, refactoring and source map.","Project",AstraSystem.MIND,Icons.Outlined.Code,"Local source tools"),
    FORGE("forge","AstraForge","Generate a reviewed starter or coordinate a development mission.","Project",AstraSystem.FORGE,Icons.Outlined.AutoAwesome,"Project creation"),
    STUDIO("studio","AstraStudio","Editor appearance, merge tools and source annotations.","Project",AstraSystem.CORE,Icons.Outlined.Edit,"Local editor tools"),
    DROID("droid","AstraDroid","Android resources, manifest actions and package optimization.","Project",AstraSystem.CORE,Icons.Outlined.Android,"Android development"),
    DEBUG("debug","AstraDebug","Local tests, coverage and controlled mutation testing.","Project",AstraSystem.CORE,Icons.Outlined.BugReport,"Test laboratory"),
    CAPSULE("capsule","Time Machine & Capsule","Portable project/runtime archives and recovery checkpoints.","Project",AstraSystem.CORE,Icons.Outlined.History,"Review before restore"),
    SYNC("sync","AstraCloud · Sync","Cross-device synchronization and session handoff.","Project",AstraSystem.CLOUD,Icons.Outlined.Sync,"Authorized devices"),
    GUARDIAN("guardian","Architecture guardian","Review project boundaries and detect forbidden references.","Project",AstraSystem.SHIELD,Icons.Outlined.Security,"Local rules"),
    RUNTIME("runtime","AstraRuntime","Configure compatible runtimes, Linux userspaces and offline packs.","Builds",AstraSystem.RUNTIME,Icons.Outlined.Terminal,"Compatible toolchains"),
    ENGINE("engine","AstraEngine","Offline build queue, compiler/SDK setup, locks and verified build cache.","Builds",AstraSystem.RUNTIME,Icons.Outlined.Build,"Local build engine"),
    RESOURCES("resources","AstraSystem","Inspect measured phone resources and choose safe workload limits.","Builds",AstraSystem.CORE,Icons.Outlined.Memory,"Device measurements"),
    WORKERS("workers","AstraCloud · Workers","Reviewed remote workspaces, hybrid queue and isolated build workers.","Builds",AstraSystem.CLOUD,Icons.Outlined.CloudQueue,"Authorized workers"),
    SWARM("swarm","AstraSwarm","Agent teams, workflows, specialization, budgets and independent review.","Agents",AstraSystem.SWARM,Icons.Outlined.Hub,"Authorized AI routes"),
    BRIDGE("bridge","AstraBridge","MCP, ACP, webhooks, CI integrations, plugins and custom tools.","Agents",AstraSystem.BRIDGE,Icons.Outlined.Extension,"Authorized integrations"),
    CANVAS("canvas","AstraCanvas","Visual design, responsive previews and supported editable source.","Project",AstraSystem.CANVAS,Icons.Outlined.Palette,"Visual studio",StudioPage.VISUAL),
    LAB("lab","AstraLab","Device diagnostics, debugger, profiling and screenshot comparisons.","Devices",AstraSystem.LAB,Icons.Outlined.PhoneAndroid,"Compatible device"),
    SERVER("server","AstraServer","Run reviewed local endpoints, mock APIs and supported Node/Python servers.","Services",AstraSystem.DEPLOY,Icons.Outlined.Dns,"Local services"),
    DATA("data","AstraData","Design local SQLite tables, query data and review migrations.","Services",AstraSystem.CORE,Icons.Outlined.Storage,"Local databases"),
    DEPLOY("deploy","AstraDeploy","Reviewed release workflows, authorized backend services and feedback.","Services",AstraSystem.DEPLOY,Icons.Outlined.CloudUpload,"Authorized services"),
    RELEASE("release","APK build & release","Build profiles, verified artifacts, signing review and release tools.","Builds",AstraSystem.DEPLOY,Icons.Outlined.Inventory2,"Build and verify",StudioPage.BUILD),
    QUALITY("quality","Quality & accessibility","Inspect labels, touch targets, contrast and Android translations.","Quality",AstraSystem.SHIELD,Icons.Outlined.CheckCircle,"Local quality checks"),
    HEALTH("health","AstraShield · Health","Project health, security findings, bug review and test proposals.","Maintenance",AstraSystem.SHIELD,Icons.Outlined.Shield,"Verify before changes"),
    VAULT("vault","AstraVault","Protected workspaces, credentials, revisions and recovery.","Snapshots",AstraSystem.CORE,Icons.Outlined.Lock,"Local protection"),
    AUTOMATION("automation","AstraAutomation","Local workflow graphs, triggers, tests, repairs and Pocket CI.","Automation",AstraSystem.CORE,Icons.Outlined.AccountTree,"Reviewed local workflows"),
    OPERATING("operating","AstraCore · Activity","Real operation receipts, permission scopes and recovery links.","Operating",AstraSystem.CORE,Icons.Outlined.Dashboard,"Actual audit receipts"),
    TERMINAL_PRO("terminal-pro","AstraTerminal Pro","Named shell sessions, profiles, command tools, debugger and output visuals.","Builds",AstraSystem.RUNTIME,Icons.Outlined.Terminal,"Interactive local terminal"),
    GIT_PRO("git-pro","AstraGit Pro","Reviewed local history, staging, stashes, worktrees, hooks and bundles.","Project",AstraSystem.CORE,Icons.Outlined.AccountTree,"Offline source control"),
    NETWORK_PRO("network-pro","AstraNetwork","HTTP, GraphQL, WebSocket, local traffic, TLS and API specification tools.","Services",AstraSystem.DEPLOY,Icons.Outlined.Dns,"Local network laboratory"),
    TOOLCHAIN_PRO("toolchain-pro","AstraToolchain","Manage local packages, dependencies, downloads, verification and compatibility.","Builds",AstraSystem.RUNTIME,Icons.Outlined.Build,"Local package management"),
    DEVICE_PRO("device-pro","AstraDevice","Authorized device connection, logs, APK comparison and actual device insights.","Devices",AstraSystem.LAB,Icons.Outlined.PhoneAndroid,"Android device development"),
    WORKSPACE_PRO("workspace-pro","AstraWorkspace","Visual dashboard, workspace recovery, notebook, board, activity and help.","Project",AstraSystem.CORE,Icons.Outlined.Dashboard,"Workspace productivity"),
    PREVIEW_PRO("preview-pro","AstraPreview","Live local web, responsive and Android resource previews.","Project",AstraSystem.CANVAS,Icons.Outlined.Visibility,"Local source previews"),
    EDITOR_X("editor-x","AstraEditor X","Binary and Unicode tools, JSON and source diff, reviewed conflict recovery.","Project",AstraSystem.CORE,Icons.Outlined.Edit,"Specialized editor"),
    ASSETS("assets","AstraAssets","Create and inspect local vectors, icons, images, fonts and color systems.","Project",AstraSystem.CANVAS,Icons.Outlined.Palette,"Offline asset studio"),
    ARCHITECT("architect","AstraArchitect","Visual source, module and navigation graphs, architecture rules and debt evidence.","Project",AstraSystem.MIND,Icons.Outlined.AccountTree,"Architecture studio"),
    KERNEL("kernel","AstraKernel","See audited execution, scope states and recovery.","Operating",AstraSystem.CORE,Icons.Outlined.Memory,"Execution and journal"),
    SANDBOX("sandbox","AstraSandbox","Configure project-specific compatible local environments and resource controls.","Builds",AstraSystem.RUNTIME,Icons.Outlined.Lock,"Project boundary"),
    DOCTOR("doctor","AstraDoctor","Run local infrastructure checks and review supported recovery.","Maintenance",AstraSystem.SHIELD,Icons.Outlined.HealthAndSafety,"Actual diagnostics"),
    BLOCKS("blocks","AstraBlocks","Build and execute supported visual blocks and reviewed offline workflows.","Automation",AstraSystem.CORE,Icons.Outlined.AccountTree,"Editable local workflows"),
    BENCH("bench","AstraBench","Measure local cache I/O, runtime hashing and phone resources.","Builds",AstraSystem.CORE,Icons.Outlined.Speed,"Measured performance"),
    ZERO("zero","AstraZero","Manage external-request blocking and check offline build readiness.","Builds",AstraSystem.RUNTIME,Icons.Outlined.CloudOff,"Offline policy"),
    TEST_EVIDENCE("test-evidence","Test Evidence","Inspect actual local test reports, compare retained results, and review target reruns.","Quality",AstraSystem.LAB,Icons.Outlined.CheckCircle,"Local verification evidence"),
    WORKSPACE_PROBLEMS("workspace-problems","Workspace Problems","Scan eligible saved source, jump to exact findings and review supported fixes.","Quality",AstraSystem.SHIELD,Icons.Outlined.BugReport,"Local source diagnostics");

    val advanced:Boolean get()=ordinal>OPERATING.ordinal
    fun visible(settings:AstraExperiencePrefs):Boolean =
        experienceWorkbenchAllowed(category,settings) &&
            (studio==null || experienceStudioAllowed(studio,settings)) &&
            (this!=BRIDGE || experienceSystemAllowed(AstraSystem.BRIDGE,settings)) &&
            (this!=PREVIEW_PRO || experienceStudioAllowed(StudioPage.PREVIEW,settings)) &&
            (this!=ASSETS || experienceStudioAllowed(StudioPage.VISUAL,settings))
    fun matches(query:String):Boolean= listOf(title,purpose,category,scopeHint,id).any{it.contains(query.trim(),ignoreCase=true)}
}

internal val workbenchCategories=listOf("All","Advanced","Project","Builds","Agents","Devices","Services","Quality","Maintenance","Snapshots","Automation","Operating")

@Composable
internal fun WorkbenchDirectory(settings:AstraExperiencePrefs,category:String,query:String,
    onCategory:(String)->Unit,onQuery:(String)->Unit,canOpen:Boolean,
    open:(WorkbenchFeature)->Unit,legacy:(String)->Unit) {
    val categories=workbenchCategories.filter{it=="All"||experienceWorkbenchAllowed(it,settings)}
    BlueprintLabel("SYSTEM DIRECTORY")
    Text("Choose a workstation",style=MaterialTheme.typography.headlineSmall)
    Note("Every card opens its own tools. Nothing runs until you choose an action and review required permissions.")
    OutlinedTextField(query,{onQuery(it.take(100))},Modifier.fillMaxWidth().testTag("workbench-system-search"),
        singleLine=true,placeholder={Text("Find a system or capability")},leadingIcon={Icon(Icons.Outlined.Search,null)},
        trailingIcon={if(query.isNotBlank())IconButton({onQuery("")}){Icon(Icons.Outlined.Close,"Clear search")}})
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        categories.forEach{item->FilterChip(category==item,{onCategory(item)},{Text(item)},enabled=canOpen,
            modifier=Modifier.testTag("workbench-category-"+item.lowercase()))}
    }
    val features=WorkbenchFeature.entries.filter{it.visible(settings)&&(category=="All"||(category=="Advanced"&&it.advanced)||it.category==category)&&it.matches(query)}
    Text("${features.size} systems & tools",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    if(features.isEmpty())Note("No matching enabled systems. Clear search or select another category.")
    // The surrounding studio already scrolls; never nest a lazy scroll container here.
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val columns=if(maxWidth>=570.dp)2 else 1
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
            features.chunked(columns).forEach{group->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    group.forEach{feature->
                        WorkbenchSystemCard(feature,canOpen,{open(feature)},Modifier.weight(1f))
                    }
                    if(group.size<columns)Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    // Existing pages remain available for people who prefer the complete page layout.
    SectionHeading("All tools")
    Note("Open the familiar complete category view when you need the full collection.")
    if(category !in setOf("All","Advanced") && category in categories){
        OutlinedButton({legacy(category)},enabled=canOpen,modifier=Modifier.fillMaxWidth().testTag("workbench-legacy-"+category.lowercase())){
            Icon(Icons.Outlined.ViewList,null);Spacer(Modifier.width(8.dp));Text("All $category tools")
        }
    }else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        categories.filter{it !in setOf("All","Advanced")}.forEach{page->
            OutlinedButton({legacy(page)},enabled=canOpen,modifier=Modifier.testTag("workbench-legacy-"+page.lowercase())){Text("All $page tools")}
        }
    }
}

@Composable
private fun WorkbenchSystemCard(feature:WorkbenchFeature,enabled:Boolean,open:()->Unit,modifier:Modifier=Modifier){
    Column(modifier.glass(radius=12).padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            Box(Modifier.size(46.dp).glass(radius=8),contentAlignment=Alignment.Center){
                Icon(feature.icon,null,tint=MaterialTheme.colorScheme.secondary,modifier=Modifier.size(26.dp))
            }
            Column(Modifier.weight(1f)){
                Text(feature.title,style=MaterialTheme.typography.titleMedium)
                Text(feature.scopeHint,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(feature.purpose,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Button(open,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
            .testTag("workbench-open-"+feature.id).semantics{contentDescription="Open "+feature.title}){
            Text("Open",Modifier.weight(1f));Icon(Icons.Outlined.ArrowForward,null)
        }
    }
}

@Composable
internal fun WorkbenchFocusedHeader(feature:WorkbenchFeature?,category:String,canBack:Boolean,back:()->Unit){
    TextButton(back,enabled=canBack,modifier=Modifier.testTag("workbench-back-directory")){
        Icon(Icons.AutoMirrored.Outlined.ArrowBack,null);Spacer(Modifier.width(6.dp));Text("System directory")
    }
    Row(Modifier.fillMaxWidth().glass(radius=16).padding(14.dp).testTag("workbench-focused-header"),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Box(Modifier.size(50.dp).glass(active=true,radius=9),contentAlignment=Alignment.Center){
            Icon(feature?.icon?:Icons.Outlined.ViewList,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f)){
            BlueprintLabel(category.uppercase())
            Text(feature?.title?:"All $category tools",style=MaterialTheme.typography.titleLarge)
            Text(feature?.purpose?:"Complete category view",style=MaterialTheme.typography.bodySmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Dedicated integration surface uses the same existing MCP/ACP and plugin panels. */
@Composable
internal fun Bench.bridgeFocusedPage(){
    var selected by remember { mutableStateOf("MCP") }
    val sections=listOf("MCP","Local MCP server","ACP","CI monitor","Webhooks","Plugin marketplace","Plugin packages","Custom tools")
    choices(sections,selected){selected=it;report=""}
    when(selected){
        "MCP"->mcpPage()
        "Local MCP server"->localMcpServerPage()
        "ACP"->acpPage()
        "CI monitor"->ciMonitorPage()
        "Webhooks"->webhookEnginePage()
        "Plugin marketplace"->pluginMarketplacePage()
        "Plugin packages"->pluginPackagePage()
        "Custom tools"->customToolPage()
    }
}
