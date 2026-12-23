package com.astracode.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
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
internal fun EditorMiniAstraBot(state: EditorMascotState, open: () -> Unit) {
    val recent = rememberUserBotActivity(UserBotActivity.Edit,state.activityStamp)
    val face = userBotExpression(state.activeAi,recent)
    Box(Modifier.size(48.dp).clickable(onClickLabel = "Open AstraBot",onClick = open)
        .semantics { contentDescription = "Mini AstraBot" }.testTag("editor-mini-astrabot"),
        contentAlignment = Alignment.Center) {
        if(rememberBotExperience().visible) AstraBot(face,Modifier.size(32.dp),announce = false,accentColor = state.settings.mascotAccent.color,
            idle = state.settings.idleGestures,idleSequence = state.settings.idleSequence,
            accessory = state.settings.mascotAccessory)
        else androidx.compose.material3.Text("AI")
    }
}
