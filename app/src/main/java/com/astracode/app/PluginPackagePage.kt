package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.AiTokenUsage

internal fun pluginSdkSample():AstraPluginPackage=AstraPluginPackage("local_reader",PluginVersion(1,0,0),
    "Read a user-selected project file",emptyMap(),listOf(CustomToolDefinition("read","Read exact project path",
        listOf(CustomParameter("path",CustomParameterType.STRING)),ChatTool.READ,"{{path}}")))

internal fun pluginSandboxSample():AstraPluginPackage=AstraPluginPackage("local_math",PluginVersion(1,0,0),"Isolated typed integer calculator",emptyMap(),listOf(CustomToolDefinition("add","Add integers in isolated JavaScript",listOf(CustomParameter("left",CustomParameterType.INTEGER),CustomParameter("right",CustomParameterType.INTEGER)),ChatTool.SANDBOX,"return String(args.left + args.right);")))

internal fun pluginDesignPrompt(description:String):String {
    require(description.length in 1..1500 && cleaned(description)==description)
    return "Propose ONE declarative AstraCode plugin package in JSON. Return JSON only, no Markdown, no native binaries or shell. " +
        "Use format astra-plugin-1 for declarative tools, or astra-plugin-2 for isolated JavaScript computation; lowercase id max 15 characters, stable numeric major.minor.patch, short description, dependencies object of exact or caret stable plugin versions, and tools array 1–8. " +
        "Each tool has id, description, operation (one of READ, LIST, FIND, SEARCH, WEB, CREATE, WRITE, SANDBOX (format 2 only)), inputTemplate, replacementTemplate (only for CREATE/WRITE), enabled=false, and fields array of {name,type} where type is STRING, INTEGER or BOOLEAN. " +
        "Declarative tools use exact {{parameter}} placeholders. Sandbox inputTemplate uses typed immutable args object and a return string; no files, DOM, network or shell. All actions reviewed later, no execution. Examples:\n"+
        pluginSdkSample().encode()+"\n"+pluginSandboxSample().encode()+"\nUser requirement:\n"+description
}

@Composable
internal fun Bench.pluginPackagePage() {
    SectionHeading("Astra declarative plugin packages")
    Note("SDK 1 contributes typed reviewed project tools. SDK 2 adds bounded pure JavaScript computation through the Android isolated JavaScript engine: immutable typed args, no project files, network, DOM or shell, fresh isolate with memory/time limits. No arbitrary native plugins or fallback to a privileged runtime. Install/update disabled until reviewed; actual invocations require fresh approval and underlying tool scope. Dependencies resolved locally.")
    val registry=run.shelf.customTools
    var preview by remember(run.workspace) { mutableStateOf<AstraPluginPackage?>(null) }
    var installed by remember(run.workspace) { mutableStateOf<List<InstalledAstraPlugin>>(emptyList()) }
    var registryError by remember(run.workspace) { mutableStateOf(false) }
    LaunchedEffect(run.workspace,run.active) {
        if(!run.active)try { installed=registry.plugins();registryError=false }
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){registryError=true;installed=emptyList()}
    }
    button("Load offline SDK example") {
        val sample=pluginSdkSample()
        set("pluginManifest",sample.encode())
        preview=sample
    }
    button("Load isolated computation SDK example") {
        val sample=pluginSandboxSample();set("pluginManifest",sample.encode());preview=sample
    }
    input("pluginDescription","Describe a plugin you want",1500,lines=3)
    task("Review API-generated plugin proposal",get("pluginDescription").isNotBlank() &&
        run.route.cli==null && run.route.model.isNotBlank()) {
        val selected=route
        require(selected.cli==null && ai.isConfigured(selected.provider)) { "Choose a connected API model." }
        val endpoint=withContext(Dispatchers.IO){checkedPrimaryEndpoint(selected)}
        val exactLabel=developmentRouteLabel(selected.provider,selected.model,endpoint)
        val prompt=pluginDesignPrompt(get("pluginDescription"))
        check(gate.review("Generate a plugin proposal with "+selected.label+"?",
            "The following description and SDK example go to "+exactLabel+"; model charges may apply. No project source or selected skills are attached.\n\n"+prompt,"Generate proposal"))
        withContext(Dispatchers.IO){checkedPrimaryEndpoint(selected,endpoint)}
        check(++calls<=24)
        budget.account(prompt,tokenLimit)
        val label=cleaned(selected.label+" / "+selected.model+" · Plugin generator").take(240)
        val recorded=try { developmentUsage.record(label,developmentTokenEstimate(prompt),false);true }
            catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){event("Plugin generator usage estimate unavailable");false}
        var usage:AiTokenUsage?=null
        var returned:String?=null
        val response=try {
            withContext(Dispatchers.IO) {
                checkedPrimaryEndpoint(selected,endpoint)
                ai.sendChatMessage(selected.provider,selected.model,endpoint,"",prompt) { e ->
                    if(e is AiStreamEvent.Usage)usage=e.usage
                }
            }.also {returned=it}
        } finally {
            if(recorded)withContext(NonCancellable) {
                runCatching { developmentUsage.outcome(label,returned?.let(::developmentTokenEstimate)?:0L,returned!=null,usage) }
            }
        }
        budget.account(response,tokenLimit)
        val parsed=AstraPluginPackage.decode(response.trim())
        preview=parsed
        set("pluginManifest",parsed.encode())
        "Validated a declarative plugin proposal; not installed or enabled. Inspect and review the package first."
    }
    input("pluginManifest","Plugin package JSON",20000,lines=8)
    task("Validate package preview",get("pluginManifest").isNotBlank()) {
        val manifest=AstraPluginPackage.decode(get("pluginManifest"))
        preview=manifest
        "Validated supported format and typed tools; dependency resolution occurs at install."
    }
    preview?.let { manifest ->
        Note("Preview · ${manifest.id} ${manifest.version} · ${manifest.description}")
        Note("Dependencies: "+manifest.dependencies.entries.joinToString { "${it.key} ${it.value}" }.ifBlank { "None" })
        manifest.toolDefinitions(false).forEach { Note(it.schemaLabel()) }
        task("Review and install disabled package") {
            val names=manifest.toolDefinitions(false).map { "custom:"+it.id }
            require(shelf.library.agents.none { agent -> names.any { it.equals(agent.name,true) } }) { "A namespaced tool conflicts with an existing agent." }
            check(gate.review("Install/dependency-check plugin package?",manifest.encode()+"\nNo actions or automatic dependencies run. Package remains disabled.","Install disabled"))
            registry.installPlugin(manifest)
            preview=null
            "Installed ${manifest.id} ${manifest.version} disabled. Enable dependencies explicitly before use."
        }
    }
    if(registryError) {
        Note("Installed package registry unavailable; plugin tool execution is blocked.")
        task("Reset unavailable plugin registry") {
            check(gate.review("Erase private plugin package registry?","All installed declarative plugin packages are removed. Direct custom tools and project files stay.","Erase packages"))
            registry.clearPlugins()
            "Plugin registry erased."
        }
    }
    installed.forEach { plugin ->
        val manifest=plugin.manifest
        Note("${manifest.id} · ${manifest.version} · "+if(plugin.enabled)"Enabled" else "Disabled")
        Note(manifest.dependencies.entries.joinToString { (id,constraint) -> "$id $constraint" }.ifBlank { "No dependencies" })
        manifest.toolDefinitions(plugin.enabled).forEach { Note(it.schemaLabel()) }
        task(if(plugin.enabled)"Disable "+manifest.id else "Enable "+manifest.id) {
            if(!plugin.enabled)check(gate.review("Enable package "+manifest.id+"?",manifest.encode()+
                "\nDependency versions and enabled scopes are rechecked. Every actual tool invocation is separately reviewed.","Enable"))
            registry.selectPlugin(manifest.id,!plugin.enabled)
            "Updated selected state; no tool executed."
        }
        task("Remove package "+manifest.id) {
            check(gate.review("Remove package?",manifest.id+" and its declarative tool definitions will be removed. Dependents must be removed first.","Remove"))
            registry.removePlugin(manifest.id)
            "Package removed."
        }
    }
}
