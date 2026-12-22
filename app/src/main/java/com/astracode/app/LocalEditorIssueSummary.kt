package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun LocalEditorIssueSummary(path: String, text: String, jump: (Int) -> Unit) {
    if (!supportsLocalEditorSyntax(path) || text.length > 131_072) return
    var issue by remember(path,text) { mutableStateOf<LocalEditorIssue?>(null) }
    LaunchedEffect(path,text) {
        delay(250)
        issue = withContext(Dispatchers.Default) { localEditorSyntax(path,text) }
    }
    val current = issue ?: return
    Surface(color = MaterialTheme.colorScheme.errorContainer,shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().testTag("local-editor-syntax")) {
        Row(Modifier.padding(start = 7.dp),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Local check · ${current.message}", modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onErrorContainer,style = MaterialTheme.typography.bodySmall,
                maxLines = 2,overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { jump(current.line) }, modifier = Modifier.testTag("local-editor-syntax-jump")) {
                Text("${current.line}:${current.column}")
            }
        }
    }
}
