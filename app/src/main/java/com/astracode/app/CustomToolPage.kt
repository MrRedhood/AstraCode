package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun Bench.customToolPage() {
    SectionHeading("Workspace custom AI tools")
    Note("Build typed named project actions or isolated JavaScript computation using supported existing tools. A selected custom tool appears in CATALOG; AI calls AGENT with input custom:<id> and one exact JSON argument object. Every invocation shows the compiled action for fresh approval; the underlying enabled tool and permissions still apply. Plan mode and read-only comparison cannot execute custom actions. No shell interpolation, privileged/native execution or sandbox fallback.")
    val registry=run.shelf.customTools
    var stored by remember(run.workspace) { mutableStateOf<List<CustomToolDefinition>>(emptyList()) }
    var registryError by remember(run.workspace) { mutableStateOf(false) }
    LaunchedEffect(run.workspace,run.active) {
        if(!run.active)try { stored=registry.directList();registryError=false }
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){registryError=true;stored=emptyList()}
    }
    if(registryError) Note("Custom tool registry could not be read; execution remains unavailable.")
    input("customId","Tool ID (letters/numbers/underscore)",32)
    input("customDescription","Describe the action",180,lines=2)
    input("customFields","Parameters: one name:TYPE per line",1000,lines=3)
    Note("Example: path:STRING. Supported types STRING, INTEGER, BOOLEAN. Up to eight fields; empty is valid for a fixed action.")
    choices(customOperations.map { it.name },get("customOperation").ifBlank { "READ" }) { set("customOperation",it) }
    val op=ChatTool.valueOf(get("customOperation").ifBlank { "READ" })
    if(op==ChatTool.SANDBOX){
        Note("Isolated computation: use immutable typed args, for example return String(args.value); No files, network, DOM or shell.")
        input("customInput","Sandbox JavaScript body",4000,lines=5)
    }else input("customInput","Input template · e.g. {{path}}",1000,lines=3)
    if(op in setOf(ChatTool.CREATE,ChatTool.WRITE)) input("customReplacement","Replacement text template",4000,lines=4)
    input("customExample","Example arguments JSON · e.g. {\"path\":\"README.md\"}",6000,lines=3)
    fun definition()=CustomToolDefinition(get("customId"),get("customDescription"),parseCustomParameters(get("customFields")),
        op,get("customInput"),if(op in setOf(ChatTool.CREATE,ChatTool.WRITE))get("customReplacement")else "")
    task("Preview compiled custom action",get("customId").isNotBlank() && get("customExample").isNotBlank()) {
        val def=definition()
        val action=def.expand(get("customExample"))
        "Preview only; no action run.\n"+def.schemaLabel()+"\n\n"+action.tool.name+"\n"+action.input+"\n"+action.replacement
    }
    task("Save disabled custom tool",get("customId").isNotBlank() && get("customDescription").isNotBlank()) {
        val def=definition()
        require(shelf.library.agents.none { it.name.equals("custom:"+def.id,true) }) { "This alias conflicts with an existing agent name." }
        registry.create(def)
        "Saved private custom tool disabled. Enable it below after review."
    }
    if(stored.isEmpty()) Note("No saved custom tools.")
    stored.forEach { item ->
        Note(item.schemaLabel())
        Note(if(item.enabled)"Selected for this workspace" else "Disabled")
        task(if(item.enabled)"Disable "+item.id else "Enable "+item.id) {
            if(!item.enabled) check(gate.review("Enable custom tool "+item.id+"?",
                item.schemaLabel()+"\nInput template: "+item.inputTemplate+"\nReplacement template: "+item.replacementTemplate+
                    "\nEach actual execution still needs fresh review and current tool permission.","Enable"))
            registry.select(item.id,!item.enabled)
            if(item.enabled)"Custom tool disabled" else "Custom tool selected; no action executed"
        }
        task("Remove "+item.id) {
            check(gate.review("Remove custom tool?","Remove "+item.id+" from this workspace. Project files are unchanged.","Remove"))
            registry.remove(item.id)
            "Custom tool removed"
        }
    }
}
