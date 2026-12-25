package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** A recovered draft is evidence, never an auto-application or a focus-stealing
 * dialog. Keep recovery visible even after the user leaves Home. */
@Composable
internal fun WorkspaceRecoveryNotice(pending:Boolean,draftCount:Int,onReview:()->Unit){
    if(!pending&&draftCount<=0)return
    Surface(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp).testTag("workspace-recovery-notice"),
        color=if(pending)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor=if(pending)MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
        shape=MaterialTheme.shapes.medium){
        Row(Modifier.padding(horizontal=10.dp,vertical=3.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Icon(Icons.Outlined.History,null,Modifier.size(20.dp))
            Column(Modifier.weight(1f)){
                Text(if(pending)"Interrupted project changes" else "Recovered editor drafts",
                    style=MaterialTheme.typography.labelLarge)
                Text(if(pending)"Review transaction recovery before continuing."
                    else "$draftCount saved "+(if(draftCount==1)"draft" else "drafts"),
                    style=MaterialTheme.typography.bodySmall)
            }
            TextButton(onReview,Modifier.heightIn(min=48.dp).testTag("workspace-recovery-open")){Text("Review")}
        }
    }
}
