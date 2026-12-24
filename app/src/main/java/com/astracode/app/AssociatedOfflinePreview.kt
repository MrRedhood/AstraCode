package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*

@Composable
internal fun AssociatedOfflinePreview(storage:WorkspaceStorage,path:String,onClose:()->Unit){
    var source by remember(storage,path){mutableStateOf<String?>(null)}
    var error by remember(storage,path){mutableStateOf("")}
    LaunchedEffect(storage,path){
        try{
            require(OfflineDocumentPreview.supports(path)&&isAiWorkspaceTextFile(path)&&!isSigningMaterial(path))
            source=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path))}
        }catch(e:CancellationException){throw e}catch(e:Exception){error=cleaned(e.message.orEmpty()).take(180)}
    }
    val exact=source
    if(exact==null)Dialog(onDismissRequest=onClose){
        Surface {
            Column(Modifier.padding(16.dp)){
                Text(if(error.isBlank())"Loading safe local preview…" else error)
                TextButton(onClose){Text("Close")}
            }
        }
    }else LiveOfflineDocumentPreview(path,exact,onClose)
}
