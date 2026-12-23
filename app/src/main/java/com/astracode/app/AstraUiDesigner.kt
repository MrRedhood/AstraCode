package com.astracode.app

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun AstraUiDesigner(store: AstraDesignStore, close: () -> Unit) {
    var screen by remember(store) { mutableStateOf(DesignScreen.Editor) }
    var preview by remember(store, screen) { mutableStateOf(store.draft(screen) ?: store[screen]) }
    var request by remember(store, screen) { mutableStateOf("") }
    var json by remember(store, screen) { mutableStateOf("") }
    var showJson by remember(store) { mutableStateOf(false) }
    var message by remember(store, screen) { mutableStateOf(if (store.draft(screen) != null) "Unapplied preview restored." else "") }
    fun updatePreview(next: ScreenDesign) {
        if (next.screen != screen) return
        store.saveDraft(next)
        preview = next
    }
    fun applyProposal(change: () -> ScreenDesign) {
        runCatching(change).onSuccess {
            updatePreview(it)
            message = "Preview updated. Apply to change the selected screen."
        }.onFailure { message = it.message ?: "Unsupported design." }
    }
    AlertDialog(onDismissRequest = close, title = { Text("AstraBot UI Designer") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Note("Works offline. It changes supported controls, text zoom and appearance, not shortcuts’ actions, files, navigation or app code.")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DesignScreen.entries.forEach { item ->
                    FilterChip(selected = screen == item, onClick = { screen = item },
                        label = { Text(item.title) }, modifier = Modifier.testTag("design-screen-" + item.name))
                }
            }
            OutlinedTextField(request, { request = it.take(160) }, label = { Text("Ask AstraBot (offline)") },
                placeholder = { Text("Make text bigger") }, modifier = Modifier.fillMaxWidth().testTag("design-local-request"))
            TextButton(onClick = { applyProposal { localDesignRequest(preview, request) } }, enabled = request.isNotBlank()) {
                Text("Preview request")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Text zoom: ${preview.zoom}%", Modifier.weight(1f))
                TextButton(onClick = { updatePreview(preview.copy(zoom = (preview.zoom - 5).coerceAtLeast(80))) },
                    enabled = preview.zoom > 80) { Text("Zoom out") }
                TextButton(onClick = { updatePreview(preview.copy(zoom = (preview.zoom + 5).coerceAtMost(125))) },
                    enabled = preview.zoom < 125) { Text("Zoom in") }
            }
            Text("Android text scaling is preserved. Touch targets don’t shrink.", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DesignPalette.entries.forEach { tone ->
                    FilterChip(selected = preview.palette == tone, onClick = { updatePreview(preview.copy(palette = tone)) },
                        label = { Text(if (tone == DesignPalette.HighContrast) "High contrast" else tone.name) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DesignSpacing.entries.forEach { option ->
                    FilterChip(selected = preview.spacing == option, onClick = { updatePreview(preview.copy(spacing = option)) },
                        label = { Text(option.name) })
                }
            }
            // Keep draft controls in the vertical dialog flow, not a nested horizontal scroller.
            // They must remain reachable on small screens and at large text sizes.
            TextButton(onClick = {
                updatePreview(ScreenDesign(screen))
                message = "Default layout previewed. Apply to reset this screen."
            }, modifier = Modifier.fillMaxWidth()) { Text("Reset preview") }
            TextButton(onClick = {
                store.discardDraft(screen)
                preview = store[screen]
                message = "Unapplied preview discarded."
            }, enabled = preview != store[screen], modifier = Modifier.fillMaxWidth().testTag("design-discard-preview")) {
                Text("Discard preview")
            }
            Text("Edit layout", style = MaterialTheme.typography.titleSmall)
            Note("Long-press a handle and drag up or down, or use the move buttons. Essential controls remain available.")
            val displayed = preview
            displayed.order.forEachIndexed { index, id ->
                key(displayed.screen, id) {
                    val originalLabel = displayed.screen.controls.getValue(id)
                    if (id !in displayed.screen.essential) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = id !in displayed.hidden, onCheckedChange = { visible ->
                            if (preview.screen == displayed.screen) updatePreview(preview.visible(id, visible))
                        },
                            modifier = Modifier.testTag("design-visible-" + id))
                        Text((if (id in displayed.hidden) "Hidden: " else "Visible: ") + originalLabel)
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) {
                        val onMove by rememberUpdatedState<(Int) -> Unit>({ distance -> if (preview.screen == displayed.screen) updatePreview(preview.move(id, distance)) })
                        var dragging by remember { mutableStateOf(false) }
                        Text(if (dragging) "↕" else "≡", Modifier.sizeIn(minWidth=40.dp,minHeight=48.dp)
                            .semantics { contentDescription = "Drag " + originalLabel }
                            .pointerInput(id) {
                                var distance = 0f
                                detectDragGesturesAfterLongPress(onDragStart = { distance = 0f; dragging = true },
                                    onDragCancel = { dragging = false }, onDragEnd = {
                                        val step = (distance / 66.dp.toPx()).roundToInt()
                                        if (step != 0) onMove(step)
                                        dragging = false
                                    }
                                ) { event, step -> event.consume(); distance += step.y }
                            }.testTag("design-drag-" + id), style = MaterialTheme.typography.titleLarge)
                        OutlinedTextField(displayed.labels[id].orEmpty(), { label ->
                            if (preview.screen == displayed.screen) runCatching { preview.relabel(id, label.take(24)) }
                                .onSuccess { updatePreview(it) }.onFailure { message = "Use a short, plain label." }
                        }, placeholder = { Text(originalLabel) }, singleLine = true,
                            modifier = Modifier.weight(1f).testTag("design-label-" + id))
                        TextButton(onClick = { onMove(-1) }, enabled = index > 0, modifier = Modifier
                            .semantics { contentDescription = "Move " + originalLabel + " up" }
                            .testTag("design-up-" + id)) { Text("↑") }
                        TextButton(onClick = { onMove(1) }, enabled = index < displayed.order.lastIndex, modifier = Modifier
                            .semantics { contentDescription = "Move " + originalLabel + " down" }
                            .testTag("design-down-" + id)) { Text("↓") }
                    }
                }
            }
            Text("Appearance preview", style = MaterialTheme.typography.titleSmall)
            AstraScreenDesign(preview) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(Modifier.fillMaxWidth().padding(preview.spacing.gap.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(screen.title, style = MaterialTheme.typography.titleMedium)
                        Text("Sample text", style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(preview.spacing.gap.dp)) {
                            preview.visibleOrder.forEach { Text(preview.label(it), color = MaterialTheme.colorScheme.primary) }
                        }
                    }
                }
            }
            TextButton(onClick = { showJson = !showJson }) { Text(if (showJson) "Hide design JSON" else "Import design JSON") }
            if (showJson) {
                OutlinedTextField(json, { json = it.take(2_400) }, label = { Text("Design JSON") }, maxLines = 4)
                TextButton(onClick = { applyProposal { ScreenDesign.decode(json, screen) } },
                    enabled = json.isNotBlank()) { Text("Preview JSON") }
            }
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("astra-designer-status"))

        }
    }, confirmButton = {
        TextButton(onClick = {
            store.apply(preview)
            message = "Applied to " + screen.title.lowercase() + "."
        }, enabled = preview != store[screen]) { Text("Apply to screen") }
    }, dismissButton = {
        Row {
            val selected = screen
            TextButton(
                enabled = store.canUndo(selected),
                modifier = Modifier.testTag("astra-designer-undo").semantics { contentDescription = "Undo last applied design" },
                onClick = {
                    if (store.undo(selected)) {
                        preview = store[selected]
                        message = "Previous layout restored."
                    }
                },
            ) { Text("Undo") }
            TextButton(onClick = close, modifier = Modifier.testTag("astra-designer-close")) { Text("Close") }
        }
    })
}
