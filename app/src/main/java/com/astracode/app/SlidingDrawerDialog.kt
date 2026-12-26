package com.astracode.app

import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlin.math.roundToInt

/**
 * Keep the actual native modal window for Back, focus and accessibility,
 * but replace its window transition with a directional navigation drawer.
 * The panel slides independently of the underlying screen; only the scrim fades.
 */
@Composable
internal fun SlidingDrawerDialog(
    onClose: () -> Unit,
    widthFor: (Dp) -> Dp,
    scrimColor: Color,
    scrimTag: String,
    content: @Composable (Modifier, (() -> Unit) -> Unit, Boolean) -> Unit,
) {
    val motion = LocalAstraMotionAllowed.current
    val progress = remember { Animatable(if (motion) 0f else 1f) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var dispatched by remember { mutableStateOf(false) }
    val latestClose by rememberUpdatedState(onClose)
    val requestExit: (() -> Unit) -> Unit = { action ->
        // One gesture owns the exit. A second tap, Back or route cannot
        // dispatch while the first is sliding away.
        if (pending == null) pending = action
    }

    LaunchedEffect(pending, motion) {
        val action = pending
        if (action == null) {
            if (motion) progress.animateTo(1f, tween(240, easing = FastOutSlowInEasing))
            else progress.snapTo(1f)
        } else {
            if (!dispatched) {
                if (motion) progress.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
                // Reduced motion keeps the panel still and dispatches without
                // awaiting decorative animation frames.
                dispatched = true
                action()
            }
            // Normally the host removes the drawer in response to the action.
            // If a reviewed navigation was refused, allow the still-mounted
            // drawer to return rather than leaving an invisible modal blocker.
            withFrameNanos { }
            dispatched = false
            pending = null
        }
    }

    Dialog(onDismissRequest = { requestExit(latestClose) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(dialogWindow) {
            // This is the dedicated Compose dialog Window, never the host
            // Activity. The Compose scrim is the only dimming surface.
            dialogWindow?.setWindowAnimations(0)
            dialogWindow?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            onDispose { }
        }
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()
            .background(scrimColor.copy(alpha = scrimColor.alpha * progress.value))
            .testTag("editor-hamburger-drawer")) {
            val drawerWidth = widthFor(maxWidth).coerceIn(0.dp, maxWidth)
            val visibleWidth = drawerWidth * progress.value
            // Only the visible region to the right is the dismiss target.
            // This keeps its real touch/semantics bounds outside the panel.
            Box(Modifier.align(AbsoluteAlignment.TopRight)
                .width((maxWidth - visibleWidth).coerceAtLeast(0.dp)).fillMaxHeight()
                .clickable(enabled = pending == null, role = Role.Button) { requestExit(latestClose) }
                .semantics { contentDescription = "Dismiss menu" }.testTag(scrimTag))
            val panel = Modifier.align(AbsoluteAlignment.TopLeft)
                .width(drawerWidth).fillMaxHeight()
                .absoluteOffset {
                    IntOffset((drawerWidth.toPx() * (progress.value - 1f)).roundToInt(), 0)
                }
            content(panel, requestExit, pending != null)
        }
    }
}
