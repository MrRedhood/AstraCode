package com.astracode.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal data class EditorMascotState(
    val settings: AstraWorkspaceOptions, val activityStamp: Any?, val activeAi: Expression?,
)

internal fun workspaceMascotActivity(building: Boolean, terminal: Boolean, team: Boolean, ai: Boolean, taskPose:Expression?=null): Expression? = when {
    building -> Expression.Building
    terminal -> Expression.Terminal
    team -> taskPose ?: Expression.Team
    ai -> Expression.Thinking
    else -> null
}

@Composable
internal fun EditorMiniAstraBot(state: EditorMascotState, gazeTargetInRoot:Offset?=null, open: () -> Unit) {
    val recent = rememberUserBotActivity(UserBotActivity.Edit,state.activityStamp)
    val face = userBotExpression(state.activeAi,recent)
    var center by remember{mutableStateOf<Offset?>(null)}
    Box(Modifier.size(48.dp).onGloballyPositioned{center=it.boundsInRoot().center}.clickable(onClickLabel = "Open AstraBot",onClick = open)
        .semantics { contentDescription = "Mini AstraBot" }.testTag("editor-mini-astrabot"),
        contentAlignment = Alignment.Center) {
        if(rememberBotExperience().visible) AstraBot(face,Modifier.size(32.dp),announce = false,accentColor = state.settings.mascotAccent.color,
            idle = state.settings.idleGestures,idleSequence = state.settings.idleSequence,
            accessory = state.settings.mascotAccessory,externalGaze=robotGazeVector(center,gazeTargetInRoot))
        else androidx.compose.material3.Text("AI")
    }
}
