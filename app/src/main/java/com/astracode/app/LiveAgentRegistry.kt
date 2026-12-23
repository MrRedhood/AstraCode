package com.astracode.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal data class LiveAgentRow(val label:String,val status:String)
internal data class LiveAgentActivity(val workspaceId:String,val projectLabel:String,val lane:String,val rows:List<LiveAgentRow>)
internal data class LiveAgentSnapshot(val activities:List<LiveAgentActivity> = emptyList(),val overflow:Boolean=false)

internal fun liveWorkspaceId(workspace:String)=contentId(workspace.toByteArray()).take(12)
internal fun liveSafeLabel(value:String)=cleaned(value).filterNot(Char::isISOControl).take(100)
internal fun liveProjectLabel(directory:String,id:String):String {
    val basename=directory.trimEnd('/','\\').substringAfterLast('/').substringAfterLast('\\')
    return liveSafeLabel(basename).ifBlank { "Workspace $id" }
}

/** Process-local active state only. No model prompts, source paths, commands or raw results. */
internal class LiveAgentRegistry {
    private val entries=linkedMapOf<String,LiveAgentActivity>()
    private val mutable=MutableStateFlow(LiveAgentSnapshot())
    val state:StateFlow<LiveAgentSnapshot> get()=mutable

    @Synchronized fun publish(owner:String,workspace:String,directory:String,lane:String,rows:List<LiveAgentRow>,active:Boolean) {
        val key="$owner|$lane"
        if(!active || rows.isEmpty())entries.remove(key)
        else {
            val id=liveWorkspaceId(workspace)
            entries[key]=LiveAgentActivity(id,liveProjectLabel(directory,id),liveSafeLabel(lane),
                rows.take(20).map { LiveAgentRow(liveSafeLabel(it.label),liveSafeLabel(it.status)) })
        }
        mutable.value=LiveAgentSnapshot(entries.values.take(40),entries.size>40)
    }
    @Synchronized fun removeOwner(owner:String) {
        entries.keys.removeAll { it.startsWith("$owner|") }
        mutable.value=LiveAgentSnapshot(entries.values.take(40),entries.size>40)
    }
}
internal val liveAgentRegistry=LiveAgentRegistry()
