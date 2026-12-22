package com.astracode.app

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.buildengine.BuildExecutionResult
import kotlinx.coroutines.delay

internal fun buildAchievementTimestamp(result: BuildExecutionResult, observedAt: Long): Long? =
    observedAt.takeIf { result.succeeded }

internal fun missionCompletionVerified(state: MissionState): Boolean =
    state.phase == MissionPhase.DONE && !state.running && state.checks.buildExited && state.checks.testsExited &&
        (!state.spec.android || (state.checks.unitCount ?: 0) > 0 && state.artifacts.isNotEmpty()) &&
        (!state.spec.device || state.checks.device != MissionDeviceEvidence.NotRecorded)

@Composable
internal fun VerifiedAstraBotBadge(label: String, verifiedAt: Long, options: AstraWorkspaceOptions) {
    val remaining = (3400L - (SystemClock.elapsedRealtime() - verifiedAt)).coerceIn(0,3400)
    var animate by remember(verifiedAt) { mutableStateOf(remaining > 0) }
    LaunchedEffect(verifiedAt) {
        delay(remaining)
        animate = false
    }
    Row(Modifier.testTag("verified-astrabot-badge"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AstraBot(Expression.Happy, Modifier.size(38.dp), active = animate, accentColor = options.mascotAccent.color,
            announce = false,pose = verifiedCelebration(true,verifiedAt.toInt()), accessory = options.mascotAccessory)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
