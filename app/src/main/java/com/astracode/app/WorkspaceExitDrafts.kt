package com.astracode.app

internal data class ExitDraft(val path:String,val text:String)

/** Save every exact reviewed in-memory draft, stopping before a stale or failed save. */
internal suspend fun saveWorkspaceExitDrafts(
    drafts:List<ExitDraft>,
    isCurrent:()->Boolean,
    currentText:(String)->String?,
    save:suspend (ExitDraft)->String?,
):String?{
    for(draft in drafts){
        if(!isCurrent())return "Workspace changed; the app was not closed."
        if(currentText(draft.path)!=draft.text)return "An open draft changed; review it before closing."
        val problem=save(draft)
        if(problem!=null)return "Could not finish saving "+draft.path.substringAfterLast('/')+": "+problem
    }
    return null
}
