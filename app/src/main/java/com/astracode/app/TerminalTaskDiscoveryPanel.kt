package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun TerminalTaskDiscoveryPanel(root:File,enabled:Boolean,onImport:(TerminalDiscoveredTask)->Unit){
    val scope=rememberCoroutineScope()
    var folder by remember(root){mutableStateOf("")}
    var scannedFolder by remember(root){mutableStateOf<String?>(null)}
    var report by remember(root){mutableStateOf<TerminalTaskDiscoveryReport?>(null)}
    var busy by remember(root){mutableStateOf(false)}
    var error by remember(root){mutableStateOf("")}
    var query by remember(root){mutableStateOf("")}
    var filter by remember(root){mutableStateOf("All")}
    var review by remember(root){mutableStateOf<TerminalDiscoveredTask?>(null)}
    review?.let{task->
        OutlinedCard(shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()){
            Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("Import task into run library?",style=MaterialTheme.typography.titleMedium)
                Text(task.description,style=MaterialTheme.typography.titleMedium)
                Text(task.origin.path,style=MaterialTheme.typography.labelMedium)
                SelectionContainer{Text(terminalRunCommand(task.step),fontFamily=FontFamily.Monospace)}
                Note("This prepares an editable name and timeout with a fixed invocation. Nothing runs now. You'll review again before execution.")
                Note("Project code can execute arbitrary commands, including npm lifecycle scripts, Make recipes or Gradle configuration. The manifest itself is fingerprinted; referenced files, included files, dependencies and script behavior are not. Review and trust project code before executing.")
                if(terminalStepNeedsNetwork(task.step))Note("This wrapper can download a Gradle distribution before applying --offline. The saved profile requires a managed network lease and cannot start in AstraOffline mode.")
                else Note("The local profile requests offline flags where supported; it is not a network sandbox. Use airplane mode for strict disconnection.")
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Button({review=null;onImport(task)},enabled=enabled&&!busy&&scannedFolder==folder,
                        modifier=Modifier.testTag("terminal-discover-import")){Text("Prepare configuration")}
                    TextButton({review=null}){Text("Cancel")}
                }
            }
        }
        return
    }
    OutlinedCard(shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Project task discovery",style=MaterialTheme.typography.titleMedium)
            Note("Read-only scan of package.json, Makefile and literal Gradle task declarations in one directory. No commands, scripts, plugins or model calls run during discovery.")
            OutlinedTextField(folder,{folder=it.take(300);report=null;scannedFolder=null;error=""},
                modifier=Modifier.fillMaxWidth().testTag("terminal-discover-folder"),enabled=!busy&&enabled,
                singleLine=true,label={Text("Workspace-relative folder (blank = root)")})
            Button({
                val selected=folder
                report=null;scannedFolder=null;error="";busy=true
                scope.launch{
                    try{
                        val discovered=runInterruptible(Dispatchers.IO){discoverTerminalProjectTasks(root,selected)}
                        if(folder==selected){report=discovered;scannedFolder=selected}
                    }catch(cancel:CancellationException){throw cancel}
                    catch(e:Exception){error="Could not scan that directory safely. Choose an existing ordinary workspace source folder."}
                    finally{busy=false}
                }
            },enabled=enabled&&!busy,modifier=Modifier.testTag("terminal-discover-scan")){Text("Scan manifests")}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Note(error)
            report?.let{data->
                Text(data.tasks.size.toString()+" static candidate(s)",style=MaterialTheme.typography.titleSmall)
                data.notes.forEach{Note(it)}
                Note("Dynamic targets, plugin-provided tasks, included Makefiles and Python entry points are not discovered. Installed tools are checked separately before execution.")
                OutlinedTextField(query,{query=it.take(80)},singleLine=true,label={Text("Search task names")},modifier=Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    listOf("All","npm","make","gradle","Wrapper").forEach{type->
                        FilterChip(filter==type,{filter=type},{Text(type)})
                    }
                }
                val visible=data.tasks.filter{(filter=="All"||it.step.executable==filter||filter=="Wrapper"&&it.step.executable=="bash")&&it.name.contains(query,true)}
                if(visible.isEmpty())Note("No matching supported tasks.")
                visible.forEachIndexed{i,task->
                    Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant){
                        Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Text(task.description,style=MaterialTheme.typography.titleSmall)
                            Text(task.origin.path,style=MaterialTheme.typography.labelMedium)
                            if(terminalStepNeedsNetwork(task.step))Note("Connected profile required")
                            SelectionContainer{Text(terminalRunCommand(task.step),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                            TextButton({review=task},enabled=enabled&&!busy&&scannedFolder==folder,
                                modifier=Modifier.testTag("terminal-discover-review-"+i)){Text("Review import")}
                        }
                    }
                }
            }
        }
    }

}
