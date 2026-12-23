package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.astracode.app.storage.WorkspaceSafety
import kotlinx.coroutines.*

internal data class ProjectAiRules(
    val architecture:String="",val coding:String="",val testing:String="",
    val protectedPaths:List<String> = emptyList(),val share:Boolean=false,
) {
    init {
        require(listOf(architecture,coding,testing).all { it.length<=600 && cleaned(it)==it && it.none { c -> c.isISOControl() && c!='\n' } })
        require(protectedPaths.size<=20 && protectedPaths.distinct().size==protectedPaths.size)
        protectedPaths.forEach { path ->
            require(path.length in 1..240 && cleaned(path)==path && path.none(Char::isISOControl))
            val base=path.removeSuffix("/")
            require(WorkspaceSafety.validatePath(base)==base && !isSigningMaterial(base)) { "Use workspace-relative protected paths." }
        }
    }
    fun blocks(path:String):Boolean = protectedPaths.any { rule ->
        if(rule.endsWith('/')) path.startsWith(rule,ignoreCase=true) || path.equals(rule.removeSuffix("/"),ignoreCase=true) else path.equals(rule,ignoreCase=true)
    }
    fun checkMutation(paths:Collection<String>) {
        check(paths.none(::blocks)) { "This path is protected by workspace AI rules. Change the explicit project rule or edit manually." }
    }
    fun context():String = if (!share || listOf(architecture,coding,testing).all(String::isBlank)) "" else buildString {
        appendLine("User-approved project AI rules (current request and permissions take precedence):")
        if(architecture.isNotBlank()) appendLine("Architecture: $architecture")
        if(coding.isNotBlank()) appendLine("Coding: $coding")
        if(testing.isNotBlank()) appendLine("Testing: $testing")
    }
    fun record()=mapOf("architecture" to architecture,"coding" to coding,"testing" to testing,
        "protected" to protectedPaths.joinToString("\n"),"share" to if(share) "yes" else "no")
    companion object {
        fun restore(map:Map<String,String>)=ProjectAiRules(map["architecture"].orEmpty(),map["coding"].orEmpty(),map["testing"].orEmpty(),
            map["protected"].orEmpty().lineSequence().filter(String::isNotBlank).toList(),map["share"]=="yes")
    }
}
internal class ProjectAiRuleMemory(context:Context,workspace:String) {
    private val records=ProjectRecords(context,workspace)
    fun read()=ProjectAiRules.restore(records.read("project-ai-rules"))
    fun save(rules:ProjectAiRules)=records.save("project-ai-rules",rules.record())
}

@Composable
internal fun ProjectAiRulesDialog(memory:ProjectAiRuleMemory,close:()->Unit) {
    val scope=rememberCoroutineScope()
    var architecture by remember(memory) { mutableStateOf("") }
    var coding by remember(memory) { mutableStateOf("") }
    var testing by remember(memory) { mutableStateOf("") }
    var paths by remember(memory) { mutableStateOf("") }
    var share by remember(memory) { mutableStateOf(false) }
    var busy by remember(memory) { mutableStateOf(true) }
    var error by remember(memory) { mutableStateOf("") }
    var loadFailed by remember(memory) { mutableStateOf(false) }
    LaunchedEffect(memory) {
        try {
            val rules=withContext(Dispatchers.IO){memory.read()}
            architecture=rules.architecture;coding=rules.coding;testing=rules.testing
            paths=rules.protectedPaths.joinToString("\n");share=rules.share
        } catch(e:CancellationException){throw e}catch(_:Exception){error="Could not load rules.";loadFailed=true}
        finally{busy=false}
    }
    AlertDialog(onDismissRequest=close,title={Text("Project AI rules")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Note("Workspace rules are optional and encrypted locally. Architecture, coding and testing instructions can be sent to future selected models only if sharing is enabled.")
            OutlinedTextField(architecture,{architecture=it.take(600)},label={Text("Architecture rules")},maxLines=3,enabled=!busy)
            OutlinedTextField(coding,{coding=it.take(600)},label={Text("Coding rules")},maxLines=3,enabled=!busy)
            OutlinedTextField(testing,{testing=it.take(600)},label={Text("Testing rules")},maxLines=3,enabled=!busy)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Share these rules in Chat and Development",Modifier.weight(1f))
                Switch(share,{share=it},enabled=!busy)
            }
            OutlinedTextField(paths,{paths=it.take(4820)},label={Text("Protect relative files or directory/ · one per line")},maxLines=5,enabled=!busy)
            Note("Protected paths block AstraCode direct AI/tool changes even under full access. Commands require fresh approval while protection is active; external processes and manually reviewed source changes are not OS-sandboxed.")
            if(error.isNotBlank()) Note(error)
        }
    },confirmButton={TextButton(onClick={
        busy=true;error=""
        scope.launch {
            try {
                val rules=ProjectAiRules(architecture.trim(),coding.trim(),testing.trim(),
                    paths.lineSequence().map(String::trim).filter(String::isNotBlank).distinct().toList(),share)
                withContext(Dispatchers.IO){memory.save(rules)}
                close()
            } catch(e:CancellationException){throw e}catch(e:Exception){error=cleaned(e.message.orEmpty()).take(200).ifBlank{"Could not save rules."}}
            finally{busy=false}
        }
    },enabled=!busy&&!loadFailed){Text("Save project rules")}},dismissButton={TextButton(close){Text("Cancel")}})
}
