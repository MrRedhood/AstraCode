package com.astracode.app

/** A clean-looking buffer is not sufficient while a save still owns the
 * workspace. The count covers mutex waiters and post-save linked propagation,
 * which can remain active after savingEditorPath becomes null. Native writers
 * and the manual Gradle wrapper must not begin during that interval. */
internal fun nativeSaveOrRecoveryBlocksMutation(
    pendingRecovery:Boolean,
    workspaceSaveCount:Int,
    savingEditorPath:String?,
    autosaveInProgress:Boolean,
    standaloneSaveInProgress:Boolean,
):Boolean=pendingRecovery||workspaceSaveCount!=0||savingEditorPath!=null||
    autosaveInProgress||standaloneSaveInProgress
