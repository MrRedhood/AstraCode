package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AstraOfflineNetwork

@Composable
internal fun AstraOfflineSettingsPanel(){
    val context=LocalContext.current
    var enabled by remember{mutableStateOf(AstraOfflineNetwork.enabled)}
    var dialog by remember{mutableStateOf<Boolean?>(null)}
    var notice by remember{mutableStateOf("")}
    DisposableEffect(context){
        val prefs=context.getSharedPreferences(AstraOfflineNetwork.PREFERENCES,Context.MODE_PRIVATE)
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,key->
            if(key==AstraOfflineNetwork.KEY)enabled=AstraOfflineNetwork.enabled
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("AstraOffline",style=MaterialTheme.typography.titleMedium)
        Note(if(enabled)"App-managed external requests blocked. Local IDE, cache tools, supported Pocket builds and private local services remain available."
        else "Online services are available only under their existing permissions and configured credentials.")
        Note("Offline mode is a local policy, not an Android firewall or VPN. Stop already launched external tools and use airplane mode for strict network isolation from arbitrary trusted terminal commands, local servers, user-hosted web code and other apps. Existing external operations are not rolled back.")
        OutlinedButton({dialog=!enabled}){Text(if(enabled)"Disable AstraOffline" else "Enable AstraOffline")}
        if(notice.isNotBlank())Note(notice)
        if(ManagedAdbDevelopmentSessions.snapshot(context).daemonUnconfirmed)Note("ADB closure is not verified. Workstations → AstraDevice → Connect: review stopping the local ADB server or verify it stopped before enabling offline mode.")
    }
    dialog?.let{next->
        AlertDialog(onDismissRequest={dialog=null},title={Text(if(next)"Enable AstraOffline?" else "Enable online services again?")},
            text={Text(if(next)"Block new app-managed public HTTP, online AI/provider, GitHub, package download, external deployment, worker and browser requests. Finish or close tracked external sessions first. Existing local permissions do not change."
            else "Remove the offline policy. Existing tool grants and explicit approvals still apply. Previously opted-in monitors may resume when due; no new release, upload or retry is requested here.")},
            confirmButton={
                TextButton({
                    dialog=null
                    runCatching{AstraOfflineNetwork.setOffline(context,next)}.onSuccess{
                        enabled=AstraOfflineNetwork.enabled
                        notice=if(enabled)"AstraOffline enabled." else "Online policy restored; previously enabled monitors may resume."
                    }.onFailure{enabled=AstraOfflineNetwork.enabled;notice=it.message.orEmpty().take(400)}
                }){Text(if(next)"Enable offline mode" else "Disable offline mode")}
            },dismissButton={TextButton({dialog=null}){Text("Cancel")}})
    }
}
