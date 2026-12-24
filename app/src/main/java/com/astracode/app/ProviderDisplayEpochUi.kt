package com.astracode.app

import androidx.compose.runtime.*
import android.os.Handler
import android.os.Looper
import com.astracode.connectors.ProviderCredentialDisplayEpoch
import com.astracode.connectors.WorkspaceAiAssistant
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** No prefs, digest, or credential monitor access on streamed composition frames. */
@Composable
internal fun rememberCredentialDisplayEpoch(assistant:WorkspaceAiAssistant):State<ProviderCredentialDisplayEpoch>{
    val state=remember(assistant){mutableStateOf(assistant.modelSafetyDisplayEpoch())}
    DisposableEffect(assistant){
        val closed=AtomicBoolean(false)
        val main=Handler(Looper.getMainLooper())
        val subscription=assistant.observeModelSafetyDisplayEpoch{next->
            main.post{
                if(!closed.get()&&next.sequence>=state.value.sequence)state.value=next
            }
        }
        onDispose{closed.set(true);subscription.close()}
    }
    return state
}

/** Passive labels use the exact credential-aware check off Main, without changing
 * the saved ChatRoute or making a provider call. A changed epoch/route starts
 * hidden; a rejected or superseded result can never publish the raw model ID. */
@Composable
internal fun rememberPassiveModelLabel(assistant:WorkspaceAiAssistant,route:ChatRoute,base:String):String{
    val epoch by rememberCredentialDisplayEpoch(assistant)
    var safe by remember(assistant,route,base,epoch){mutableStateOf<Boolean?>(if(route.model.isBlank())true else null)}
    LaunchedEffect(assistant,route,base,epoch){
        val checked=epoch
        if(checked.changing||route.model.isBlank())return@LaunchedEffect
        val valid=withContext(Dispatchers.IO){assistant.providerModelIdIsSafe(route.provider,route.model,base)}
        if(assistant.modelSafetyDisplayEpoch()==checked)safe=valid
    }
    return when(safe){true->route.modelLabel;false->"Review model ID";null->"Checking model…"}
}
