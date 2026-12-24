package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.app.storage.ManualWorkspaceSyncPlan

@Composable
internal fun ManualWorkspaceSyncDialog(
    entryName:String,
    privateActive:Boolean,
    externalFolders:List<Pair<String,String>>,
    selectedUri:String,
    externalName:String,
    selectedTargetValid:Boolean,
    busy:Boolean,
    selectTarget:(String)->Unit,
    addTarget:()->Unit,
    review:(Boolean)->ManualWorkspaceSyncPlan?,
    execute:(ManualWorkspaceSyncPlan)->Unit,
    dismiss:()->Unit,
){
    var plan by remember(entryName,selectedUri){mutableStateOf<ManualWorkspaceSyncPlan?>(null)}
    val reviewed=plan
    AlertDialog(
        onDismissRequest={if(!busy)dismiss()},
        title={Text("Sync "+entryName)},
        text={
            Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                if(busy){
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Syncing the reviewed paths. Keep this workspace open until the operation finishes.")
                }else if(reviewed!=null){
                    Text(if(reviewed.appToExternal) "Source: Private workspace /"+reviewed.privatePath else "Source: "+externalName+" /"+reviewed.externalPath)
                    Text(if(reviewed.appToExternal) "Destination: "+externalName+" /"+reviewed.externalPath else "Destination: Private workspace /"+reviewed.privatePath)
                    Text("Saved external folder: "+reviewed.externalTreeUri)
                    Text("The source replaces the destination. Destination-only files inside a mirrored folder may be removed. This also saves a link for future synchronization.")
                    Button(onClick={execute(reviewed)},modifier=Modifier.fillMaxWidth().testTag("sync-confirm-reviewed")){
                        Text("Replace destination and sync")
                    }
                    TextButton(onClick={plan=null},modifier=Modifier.fillMaxWidth()){Text("Choose another direction")}
                }else{
                    if(privateActive){
                        Text("Choose a saved external folder, then review which side replaces the other.")
                        if(externalFolders.isEmpty()){
                            Text("Add an external folder before syncing.")
                            TextButton(onClick=addTarget,modifier=Modifier.fillMaxWidth().testTag("sync-add-external-folder")){Text("Add external folder")}
                        }else{
                            Column(Modifier.heightIn(max=180.dp).verticalScroll(rememberScrollState())){
                                externalFolders.forEach{(id,name)->
                                    TextButton(onClick={selectTarget(id)},modifier=Modifier.fillMaxWidth().testTag("sync-target-"+name)){
                                        Text((if(selectedUri==id)"✓ " else "")+name)
                                    }
                                }
                            }
                        }
                    }else Text("External folder: "+externalName)
                    Button(onClick={plan=review(true)},enabled=selectedTargetValid,modifier=Modifier.fillMaxWidth().testTag("sync-app-to-external")){Text("App → external storage")}
                    Button(onClick={plan=review(false)},enabled=selectedTargetValid,modifier=Modifier.fillMaxWidth().testTag("sync-external-to-app")){Text("External storage → app")}
                }
            }
        },
        confirmButton={TextButton(onClick=dismiss,enabled=!busy){Text("Cancel")}},
    )
}
