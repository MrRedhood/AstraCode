package com.astracode.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass

/** Bound a tab in the horizontal strip even when the filename/group label is
 * very long. Dirty status stays visible before the ellipsis. The close control
 * only requests closing; the editor still owns all save/discard decisions. */
@Composable
internal fun EditorTabControl(path:String,label:String,active:Boolean,dirty:Boolean,
    onSelect:()->Unit,onClose:()->Unit) {
    val suffix=path.replace("/","__")
    val colors=MaterialTheme.colorScheme
    // A selected tab reads like a physical file tab: clear accent edge,
    // quiet inactive background, with the unsaved marker still independent.
    Row(Modifier.glass(active,radius=12),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.width(3.dp).height(24.dp).clip(MaterialTheme.shapes.extraSmall)
            .background(if(active)colors.primary else colors.outlineVariant))
        Row(Modifier.widthIn(min=72.dp,max=180.dp).heightIn(min=48.dp)
            .clip(MaterialTheme.shapes.small)
            .selectable(selected=active,role=Role.Tab,onClick=onSelect)
            .semantics{if(dirty)stateDescription="Unsaved changes"}
            .testTag("editor-tab-"+suffix).padding(horizontal=10.dp,vertical=6.dp),
            verticalAlignment=Alignment.CenterVertically){
            if(dirty){
                Box(Modifier.size(8.dp).clip(CircleShape).background(colors.tertiary))
                Spacer(Modifier.width(6.dp))
            }
            Text(label,Modifier.weight(1f,fill=false),maxLines=1,overflow=TextOverflow.Ellipsis,
                style=MaterialTheme.typography.labelLarge,color=if(active)colors.primary else colors.onSurfaceVariant)
        }
        IconButton(onClose,Modifier.size(48.dp).testTag("editor-tab-close-"+suffix)){
            Icon(Icons.Outlined.Close,contentDescription="Close "+path,modifier=Modifier.size(18.dp),
                tint=colors.onSurfaceVariant)
        }
    }
}
