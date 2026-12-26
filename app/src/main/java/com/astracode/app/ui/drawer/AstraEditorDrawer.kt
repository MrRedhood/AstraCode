package com.astracode.app.ui.drawer

import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.app.SlidingDrawerDialog

/**
 * Full-window editor navigation drawer. The existing workspace tree remains a separate view;
 * the editor drawer provides a faster route to open buffers, actions, settings, and workspace management.
 */
@Composable
fun AstraEditorDrawer(
    state: DrawerUiState,
    onEvent: (DrawerEvent) -> Unit,
    onClose: () -> Unit,
) {
    SlidingDrawerDialog(onClose,
        widthFor = { (it * 0.86f).coerceAtMost(340.dp) },
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f),
        scrimTag = "editor-drawer-outside-dismiss") { panel, exit, exiting ->
        val dispatch: (DrawerEvent) -> Unit = { event ->
            if (!exiting) {
                if (event.leavesDrawer()) exit { onEvent(event) } else onEvent(event)
            }
        }
        AstraDrawerContent(
            state = state,
            onEvent = dispatch,
            onClose = { exit(onClose) },
            modifier = panel.testTag("editor-drawer-panel"),
        )
        if (!exiting) state.optionsTarget?.let { target ->
            WorkspaceOptionsOverlay(
                workspaceName = target.name,
                onAction = { action ->
                    dispatch(DrawerEvent.WorkspaceOptionSelected(target.id, action))
                },
                onDismiss = { dispatch(DrawerEvent.WorkspaceOptionsDismissed) },
            )
        }
    }
}

/** These events already close the editor drawer at the actual workspace host.
 * Keep local section changes, options, settings adjustments and LSP controls open.
 */
private fun DrawerEvent.leavesDrawer(): Boolean = when (this) {
    is DrawerEvent.WorkspaceClicked, is DrawerEvent.BufferClicked, is DrawerEvent.BufferClosed -> true
    is DrawerEvent.WorkspaceOptionSelected -> action != WorkspaceAction.Cancel
    is DrawerEvent.Action -> when (action) {
        DrawerAction.ConfigureLanguageServer, DrawerAction.ConnectLanguageServer,
        DrawerAction.DisconnectLanguageServer, DrawerAction.GoToDefinition,
        DrawerAction.FindReferences, DrawerAction.Hover -> false
        else -> true
    }
    else -> false
}
