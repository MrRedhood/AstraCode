package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.nio.charset.CodingErrorAction

@Composable
internal fun Bench.pluginMarketplacePage() {
    SectionHeading("Declarative plugin marketplace")
    Note("Discover bundled offline packages or explicitly review a public HTTPS catalog in astra-marketplace-1 format. Remote package bytes must match the supplied SHA-256 and package ID/version; a checksum from that catalog is integrity evidence, not publisher identity. No automatic downloads, updates, activation or external execution.")
    val registry=run.shelf.customTools
    val bundled=remember { bundledPluginPackages() }
    var installed by remember(run.workspace) { mutableStateOf<List<InstalledAstraPlugin>>(emptyList()) }
    var installedAvailable by remember(run.workspace) { mutableStateOf(false) }
    var catalog by remember(run.workspace) { mutableStateOf<List<PluginCatalogEntry>>(emptyList()) }
    var loadedOrigin by remember(run.workspace) { mutableStateOf("") }
    var preview by remember(run.workspace) { mutableStateOf<AstraPluginPackage?>(null) }
    var previewSource by remember(run.workspace) { mutableStateOf("") }
    LaunchedEffect(run.workspace,run.active) {
        if(!run.active) try { installed=registry.plugins();installedAvailable=true }
            catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){installed=emptyList();installedAvailable=false}
    }
    bundled.forEach { item ->
        Note("Bundled · ${item.id} · ${item.version} · ${item.description}")
        button("Preview bundled "+item.id) { preview=item;previewSource="Bundled offline catalog" }
    }
    input("pluginCatalogUrl","Public HTTPS catalog JSON URL",1500)
    task("Review and load plugin catalog",get("pluginCatalogUrl").isNotBlank()) {
        val url=pluginCatalogUrl(get("pluginCatalogUrl"))
        check(gate.review("Fetch plugin catalog?","GET "+url.toString()+
            "\nNo credentials or project data sent. Catalog remains untrusted; links stay on this host.","Fetch catalog"))
        val entries=runInterruptible(Dispatchers.IO) {
            val bytes=fetchPluginCatalogBytes(url,262144)
            val raw=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            parsePluginCatalog(raw,url)
        }
        catalog=entries
        loadedOrigin=url.toString()
        "Loaded ${entries.size} entries; no packages installed."
    }
    if(loadedOrigin.isNotBlank()) Note("Loaded catalog: $loadedOrigin")
    if(catalog.isNotEmpty()) {
        input("pluginCatalogFilter","Filter packages")
        val found=catalog.filter { (it.id+" "+it.description).contains(get("pluginCatalogFilter"),true) }
        val shown=found.take(20)
        choices(shown.map { "${it.id} ${it.version}" },get("pluginCatalogChoice")) { set("pluginCatalogChoice",it) }
        if(found.size>20) Note("Showing first 20 matches; narrow the filter.")
        val chosen=shown.firstOrNull { "${it.id} ${it.version}"==get("pluginCatalogChoice") }
        chosen?.let { entry ->
            val local=installed.firstOrNull { it.manifest.id==entry.id }
            Note(entry.description+" · "+if(!installedAvailable)"Installed state unavailable" else if(local==null)"Not installed" else if(entry.version>local.manifest.version)"Newer version available" else "Installed version ${local.manifest.version}")
            task("Review and fetch selected manifest") {
                check(gate.review("Fetch selected plugin manifest?",entry.url+"\nExpected SHA-256 "+entry.digest+
                    "\nNo credentials or project data sent. Download is preview only.","Fetch preview"))
                val pkg=runInterruptible(Dispatchers.IO) { verifyCatalogPackage(entry,fetchPluginCatalogBytes(pluginCatalogUrl(entry.url),20000)) }
                preview=pkg;previewSource=entry.url
                "Manifest checksum and identity match the selected catalog. Review actual tool templates and dependencies before installing."
            }
        }
    }
    preview?.let { pkg ->
        Note("Preview · ${pkg.id} ${pkg.version} · $previewSource")
        Note("Dependencies: "+pkg.dependencies.entries.joinToString{ "${it.key} ${it.value}" }.ifBlank{"None"})
        pkg.toolDefinitions(false).forEach { tool -> Note(tool.schemaLabel()) }
        task("Review disabled installation or update") {
            val aliases=pkg.toolDefinitions(false).map{"custom:"+it.id}
            require(shelf.library.agents.none { agent -> aliases.any { it.equals(agent.name,true) } }) { "A plugin alias conflicts with an existing agent." }
            check(gate.review("Install or update disabled plugin?",pkg.encode()+"\nSource: "+previewSource+
                "\nDependency graph is checked locally; no auto-enable or execution.","Install disabled"))
            registry.installPlugin(pkg)
            preview=null
            "Installed ${pkg.id} ${pkg.version} disabled. Manage dependencies and selection in Plugin packages."
        }
        button("Discard package preview") { preview=null;previewSource="" }
    }
}
