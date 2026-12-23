package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal data class EditorWorkspaceLayout(
    val tree:Boolean=true,val dockExpanded:Boolean=true,val treeRight:Boolean=false,
    val treePercent:Int=22,val dockPercent:Int=30,val activeDock:Int=0,
){
    init{require(treePercent in 16..35 && dockPercent in 18..50 && activeDock in 0..2)}
}
internal object EditorWorkspaceLayouts{
    private const val PREF="astracode_editor_layouts"
    private fun key(workspace:String)=contentId(workspace.toByteArray())
    fun load(context:Context,workspace:String):EditorWorkspaceLayout{
        if(workspace.isBlank())return EditorWorkspaceLayout()
        val raw=context.getSharedPreferences(PREF,Context.MODE_PRIVATE).getString(key(workspace),null)?:return EditorWorkspaceLayout()
        return runCatching{
            val parts=raw.split(':')
            require(parts.size==6)
            fun bool(n:Int)=when(parts[n]){"1"->true;"0"->false;else->error("Invalid layout flag")}
            EditorWorkspaceLayout(bool(0),bool(1),bool(2),parts[3].toInt(),parts[4].toInt(),parts[5].toInt())
        }.getOrElse{EditorWorkspaceLayout()}
    }
    fun save(context:Context,workspace:String,layout:EditorWorkspaceLayout){
        require(workspace.isNotBlank())
        fun bit(value:Boolean)=if(value)1 else 0
        val encoded=listOf(bit(layout.tree),bit(layout.dockExpanded),bit(layout.treeRight),layout.treePercent,layout.dockPercent,layout.activeDock).joinToString(":")
        check(context.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit().putString(key(workspace),encoded).commit())
    }
}
@Composable
internal fun EditorWorkspaceLayoutDialog(initial:EditorWorkspaceLayout,onDismiss:()->Unit,onSave:(EditorWorkspaceLayout)->Unit){
    var draft by remember{mutableStateOf(initial)}
    AlertDialog(onDismissRequest=onDismiss,title={Text("Workspace layout")},text={
        Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text("Saved per workspace. Applied on compatible wide tablet/foldable/desktop Android windows; the narrow editor stays compact.")
            Row { Checkbox(draft.tree,{draft=draft.copy(tree=it)},modifier=Modifier.testTag("layout-show-tree"));Text("Show explorer") }
            Row { Checkbox(draft.treeRight,{draft=draft.copy(treeRight=it)},modifier=Modifier.testTag("layout-tree-right"));Text("Explorer on right") }
            Row { Checkbox(draft.dockExpanded,{draft=draft.copy(dockExpanded=it)});Text("Expand lower dock") }
            Text("Explorer width: ${draft.treePercent}%")
            Slider(draft.treePercent.toFloat(),{draft=draft.copy(treePercent=it.toInt().coerceIn(16,35))},valueRange=16f..35f)
            Text("Dock height: ${draft.dockPercent}%")
            Slider(draft.dockPercent.toFloat(),{draft=draft.copy(dockPercent=it.toInt().coerceIn(18,50))},valueRange=18f..50f)
            Row { listOf("Terminal","Output","Problems").forEachIndexed{index,label->
                FilterChip(draft.activeDock==index,{draft=draft.copy(activeDock=index)},{Text(label)})
            } }
            TextButton({draft=EditorWorkspaceLayout()}){Text("Reset layout draft")}
        }
    },confirmButton={TextButton({onSave(draft)},modifier=Modifier.testTag("layout-save")){Text("Save layout")}},
        dismissButton={TextButton(onDismiss){Text("Cancel")}})
}
