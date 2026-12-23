package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.connectors.ExternalInstructionGuard
import com.astracode.editor.EditorDiagnostic
import com.astracode.editor.EditorDiagnosticsUpdate
import com.astracode.editor.Utf8OffsetMapper

internal data class LspDiagnosticSource(val path:String,val uri:String,val version:Int,val source:String)
internal data class LiveLspDiagnosticRow(val severity:EditorDiagnostic.Severity,val message:String,val start:Int?,val end:Int?,val line:Int?)
internal data class LiveLspDiagnosticReceipt(val expected:LspDiagnosticSource,val serverConfirmedVersion:Boolean,
    val errors:Int,val warnings:Int,val rows:List<LiveLspDiagnosticRow>,val truncated:Boolean) {
    fun matches(path:String,source:String)=expected.path==path && expected.source==source
}

internal fun liveLspDiagnosticReceipt(expected:LspDiagnosticSource,update:EditorDiagnosticsUpdate):LiveLspDiagnosticReceipt? {
    if(expected.uri!=update.uri || expected.version!=update.documentVersion || update.diagnostics.any{it.uri!=expected.uri})return null
    val rows=update.diagnostics.take(50).map { diagnostic ->
        val raw=cleaned(diagnostic.message).take(1000)
        val message=if(ExternalInstructionGuard.detect(raw).isNotEmpty())ExternalInstructionGuard.NOTICE else raw
        val range=if(update.serverConfirmedVersion && expected.source.length<=512*1024)runCatching {
            val from=Utf8OffsetMapper.textIndexForByteOffset(expected.source,diagnostic.startOffset)
            val endIndex=Utf8OffsetMapper.textIndexForByteOffset(expected.source,diagnostic.endOffset)
            require(from<=endIndex);from to endIndex
        }.getOrNull() else null
        val line=range?.first?.let { index -> expected.source.take(index).count { it=='\n' }+1 }
        LiveLspDiagnosticRow(diagnostic.severity,message,range?.first,range?.second,line)
    }
    return LiveLspDiagnosticReceipt(expected,update.serverConfirmedVersion,
        update.diagnostics.count{it.severity==EditorDiagnostic.Severity.ERROR},
        update.diagnostics.count{it.severity==EditorDiagnostic.Severity.WARNING},
        rows,update.truncated || update.diagnostics.size>rows.size)
}

@Composable
internal fun LiveLspDiagnosticsPanel(receipt:LiveLspDiagnosticReceipt,path:String,source:String,onJump:(Int,Int)->Unit) {
    if(!receipt.matches(path,source))return
    var opened by remember(path) { mutableStateOf(false) }
    TextButton({opened=!opened},modifier=Modifier.testTag("live-lsp-diagnostics-toggle")) {
        Text("Language server · ${receipt.errors} errors, ${receipt.warnings} warnings")
    }
    if(!opened)return
    if(!receipt.serverConfirmedVersion)Note("Language server did not confirm the document version. Messages shown without positional jumps.")
    if(receipt.truncated)Note("Some diagnostics may be omitted, malformed or beyond the bounded display.")
    if(receipt.rows.isEmpty())Note("No diagnostics reported for this update.")
    Column(Modifier.fillMaxWidth().heightIn(max=150.dp).verticalScroll(rememberScrollState())) {
        receipt.rows.forEachIndexed { index,row ->
            val label=row.severity.name+(row.line?.let { " · line $it" }.orEmpty())+" · "+row.message
            if(row.start!=null && row.end!=null)TextButton({
                onJump(row.start,row.end)
            },modifier=Modifier.testTag("live-lsp-diagnostic-$index")) { Text(label) }
            else Text(label,style=MaterialTheme.typography.bodySmall)
        }
    }
}
