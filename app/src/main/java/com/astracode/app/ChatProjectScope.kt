package com.astracode.app

/** Production hosts carry an exact workspace ID. Untagged local fixtures remain supported. */
internal fun bindChatProjectAccess(workspaceId:String,access:ChatAccess?):ChatAccess?{
    val host=access?.takeIf{it.workspaceId==null||it.workspaceId==workspaceId}?:return null
    // Selected skills, custom tools and MCP connections are also workspace-bound.
    return if(host.shelf!=null&&host.shelf.workspaceId!=workspaceId)
        host.copy(shelf=null,mcpRuntime=null) else host
}

/**
 * A retained action from a previous composition may still run after the selected
 * project changes. Resolve the current handler, not the captured callback, and
 * require both workspace identity and the exact project directory.
 */
internal fun currentChatProjectAccess(
    renderedWorkspace:String,liveWorkspace:String,expected:ChatAccess?,live:ChatAccess?,
):ChatAccess?{
    if(renderedWorkspace!=liveWorkspace||expected==null)return null
    val expectedBound=bindChatProjectAccess(renderedWorkspace,expected)?:return null
    val current=bindChatProjectAccess(liveWorkspace,live)?:return null
    return current.takeIf{
        it.workspaceId==expectedBound.workspaceId&&it.directory==expectedBound.directory
    }
}
