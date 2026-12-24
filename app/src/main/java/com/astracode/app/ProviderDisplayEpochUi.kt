package com.astracode.app

import androidx.compose.runtime.*
import android.os.Handler
import android.os.Looper
import com.astracode.connectors.ProviderCredentialDisplayEpoch
import com.astracode.connectors.WorkspaceAiAssistant
import java.util.concurrent.atomic.AtomicBoolean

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
