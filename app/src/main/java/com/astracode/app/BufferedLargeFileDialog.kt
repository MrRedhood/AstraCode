package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun BufferedLargeFileDialog(root:File,path:String,onClose:()->Unit){
    var history by remember(path){mutableStateOf(emptyList<Long>())}
    var position by remember(path){mutableLongStateOf(0)}
    var jump by remember(path){mutableStateOf("")}
    var expected by remember(path){mutableStateOf<LargeFileIdentity?>(null)}
    var page by remember(path){mutableStateOf<LargeFilePage?>(null)}
    var error by remember(path){mutableStateOf("")}
    var loading by remember(path){mutableStateOf(true)}
    var reload by remember(path){mutableIntStateOf(0)}
    LaunchedEffect(root,path,position,reload){
        loading=true;error=""
        try{
            val current=withContext(Dispatchers.IO){BufferedLargeFile.page(root,path,position,expected)}
            page=current;expected=current.identity
        }catch(cancel:kotlinx.coroutines.CancellationException){throw cancel}
        catch(failure:Exception){error=failure.message?:"Cannot read page";page=null}
        finally{loading=false}
    }
    AlertDialog(onDismissRequest=onClose,title={Text("Buffered file · ${path.substringAfterLast('/')}")},text={
        Column(Modifier.fillMaxWidth()){
            Text("Read-only local paging. Only a 32 KiB window is loaded; no edit or full-file copy. Explicitly reopen a changed file.")
            if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            val current=page
            if(current!=null){
                Text("Bytes ${current.start}–${current.end} of ${current.identity.size}",Modifier.testTag("large-file-offset"))
                if(current.repaired)Text("Some invalid UTF-8 bytes display replacement characters.")
                SelectionContainer{
                    Text(current.text,Modifier.heightIn(min=90.dp,max=230.dp).verticalScroll(rememberScrollState()),
                        fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                }
                Row{
                    TextButton({position=history.last();history=history.dropLast(1)},enabled=history.isNotEmpty()&&!loading){Text("Previous page")}
                    TextButton({history=(history+current.start).takeLast(256);position=current.end},enabled=current.end<current.identity.size&&!loading,
                        modifier=Modifier.testTag("large-file-next")){Text("Next page")}
                }
                Row{
                    OutlinedTextField(jump,{jump=it.filter(Char::isDigit).take(10)},modifier=Modifier.weight(1f),
                        label={Text("Byte position")},singleLine=true)
                    TextButton({val target=jump.toLongOrNull();if(target!=null&&target in 0..current.identity.size){
                        history=(history+current.start).takeLast(256);position=target
                    }},enabled=!loading){Text("Jump")}
                }
            }
            TextButton({expected=null;history=emptyList();position=0;reload++},enabled=!loading){Text("Reopen from start")}
        }
    },confirmButton={TextButton(onClose){Text("Close")}})
}
