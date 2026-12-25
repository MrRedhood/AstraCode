package com.astracode.app

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal class WorkspaceExitDraftState {
    var show by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var closing by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    fun open(){
        if(!saving&&!closing){problem=null;show=true}
    }
}

private fun safeExitProblem(value:String)=cleaned(value).map{if(it.isISOControl()) ' ' else it}.joinToString("").take(600)

/** Root Back protects open editor buffers even when the editor is hidden. */
@Composable
internal fun WorkspaceExitDraftGuard(
    state:WorkspaceExitDraftState,
    dirtyCount:Int,
    blocked:()->Boolean,
    owned:()->Boolean,
    drafts:()->List<ExitDraft>,
    currentText:(String)->String?,
    save:suspend (ExitDraft)->String?,
    closeActivity:()->Unit,
){
    val scope=rememberCoroutineScope()
    if(!state.show)return
    fun keep(){
        if(!state.saving&&!state.closing){state.show=false;state.problem=null}
    }
    fun close(){
        // Keep the modal and its autosave suspension active until the
        // Activity is destroyed. An explicit no-save choice must not queue
        // another autosave during the closing transition.
        state.closing=true
        closeActivity()
    }
    val unavailable=state.saving||state.closing||blocked()||!owned()
    AlertDialog(
        modifier=Modifier.testTag("workspace-exit-drafts"),
        onDismissRequest=::keep,
        title={Text(if(dirtyCount>0)"Unsaved editor files" else "Close AstraCode?")},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text(if(dirtyCount==1)"One open file has unsaved changes."
                    else if(dirtyCount>1)"$dirtyCount open files have unsaved changes."
                    else "No unsaved editor files remain.")
                if(dirtyCount>0)Text("Save them before closing, or close without saving. Eligible recovery copies may remain, but recovery may not retain every edit.")
                if(state.closing)Text("Closing AstraCode…")
                else if(state.saving)Text("Saving open files…")
                else if(unavailable)Text("Wait for the current workspace task to finish.")
                state.problem?.let{Text(it,Modifier.testTag("workspace-exit-problem"),color=MaterialTheme.colorScheme.error)}
                if(dirtyCount>0)OutlinedButton(
                    onClick={
                        if(state.show&&!state.saving&&!state.closing&&!blocked()&&owned()){
                            close()
                        }
                    },
                    enabled=!unavailable,
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("workspace-exit-discard"),
                ){Text("Close without saving",color=if(!unavailable)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)}
            }
        },
        confirmButton={
            TextButton(
                onClick={
                    if(state.show&&!state.saving&&!state.closing&&!blocked()&&owned()){
                        val pending=drafts()
                        state.problem=null
                        state.saving=true
                        scope.launch(Dispatchers.Main.immediate){
                            try{
                                state.problem=saveWorkspaceExitDrafts(pending,owned,currentText,save)?.let(::safeExitProblem)
                            }catch(cancelled:CancellationException){throw cancelled}
                            catch(error:Exception){state.problem=safeExitProblem(error.message?:"Could not save every open file.")}
                            finally{state.saving=false}
                            if(state.problem==null){
                                if(!owned()||blocked()||drafts().isNotEmpty()){
                                    state.problem="Open edits or another workspace task remain. Review them before closing."
                                }else{
                                    close()
                                }
                            }
                        }
                    }
                },
                enabled=!unavailable,
                modifier=Modifier.heightIn(min=48.dp).testTag("workspace-exit-save"),
            ){Text(if(dirtyCount>0)"Save all & close" else "Close")}
        },
        dismissButton={
            TextButton(onClick=::keep,enabled=!state.saving&&!state.closing,
                modifier=Modifier.heightIn(min=48.dp).testTag("workspace-exit-keep")){
                Text("Keep editing")
            }
        },
    )
}
