package com.astra.canvas

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun AstraCanvasScreen(onAction: (Int) -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // ASTRA CANVAS ITEMS
        key(1) { AstraCanvasItem(1, "TITLE", "Canvas fixture", onAction) }
        key(2) { AstraCanvasItem(2, "BUTTON", "Run fixture", onAction) }
        key(3) { AstraCanvasItem(3, "INPUT", "Input fixture", onAction) }
        key(4) { AstraCanvasItem(4, "CHECK", "Check fixture", onAction) }
    // END ASTRA CANVAS ITEMS
    }
}

@Composable
private fun AstraCanvasItem(id: Int, kind: String, label: String, onAction: (Int) -> Unit) {
    var value by rememberSaveable { mutableStateOf("") }
    var checked by rememberSaveable { mutableStateOf(false) }
    when (kind) {
        "TITLE" -> Text(label, style = MaterialTheme.typography.headlineSmall)
        "TEXT" -> Text(label)
        "INPUT" -> OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), label = { Text(label) })
        "BUTTON" -> Button({ onAction(id) }, Modifier.fillMaxWidth()) { Text(label) }
        "CHECK" -> Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked, { checked = it }); Text(label) }
        "SWITCH" -> Row(verticalAlignment = Alignment.CenterVertically) { Switch(checked, { checked = it }); Text(label) }
        "SPACE" -> Spacer(Modifier.height(16.dp))
    }
}
