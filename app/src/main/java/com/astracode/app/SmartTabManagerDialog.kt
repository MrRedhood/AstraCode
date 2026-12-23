package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun SmartTabManagerDialog(tabs:List<EditorTab>,actions:SmartTabActions,onDismiss:()->Unit){
    AlertDialog(onDismissRequest=onDismiss,title={Text("Workspace tabs")},text={
        Column(Modifier.heightIn(max=380.dp).verticalScroll(rememberScrollState())){
            Text("Pins prevent automatic eviction. Group and reorder tabs without changing source. Save a private tab session; restore reopens saved files only, never replaces existing drafts.")
            tabs.forEachIndexed{index,tab->
                val path=tab.path
                Text(actions.metadata.label(path)+path+(if(tab.text!=tab.savedText)" · unsaved" else ""))
                Row{
                    TextButton({actions.pin(path)},Modifier.testTag("smart-tab-pin-$index")){Text(if(path in actions.metadata.pinned)"Unpin" else "Pin")}
                    TextButton({actions.move(path,-1)},enabled=index>0){Text("Up")}
                    TextButton({actions.move(path,1)},enabled=index<tabs.lastIndex){Text("Down")}
                }
                OutlinedTextField(actions.metadata.groups[path].orEmpty(),{label->actions.group(path,label.take(24))},
                    label={Text("Group")},singleLine=true,modifier=Modifier.fillMaxWidth())
            }
            TextButton(actions.groupTogether){Text("Group tabs together")}
            TextButton(actions.save,Modifier.testTag("smart-tab-save")){Text("Save tab session")}
            TextButton({onDismiss();actions.restore()},Modifier.testTag("smart-tab-restore")){Text("Restore saved tab session")}
        }
    },confirmButton={TextButton(onDismiss){Text("Close")}})
}
