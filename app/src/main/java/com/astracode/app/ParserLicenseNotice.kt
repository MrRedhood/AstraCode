package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ParserLicenseNotice(){
    val context=LocalContext.current
    var open by remember{mutableStateOf(false)}
    OutlinedButton({open=true},Modifier.fillMaxWidth()){Text("Offline parser licenses & provenance")}
    if(open){
        val contents by produceState("Loading bundled notices",context){
            value=withContext(Dispatchers.IO){
                runCatching{context.assets.open("licenses/advanced-preview-parsers.txt").bufferedReader().use{it.readText()}}
                    .getOrElse{"Bundled notices could not be opened."}
            }
        }
        AlertDialog(onDismissRequest={open=false},title={Text("Open-source parser notices")},
            text={SelectionContainer{Text(contents,Modifier.fillMaxWidth().heightIn(max=420.dp).verticalScroll(rememberScrollState()),
                style=MaterialTheme.typography.bodySmall)}},confirmButton={TextButton({open=false}){Text("Close")}})
    }
}
