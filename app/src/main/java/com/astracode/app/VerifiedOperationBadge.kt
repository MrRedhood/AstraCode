package com.astracode.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.buildengine.BuildExecutionResult

internal fun buildAchievementTimestamp(result: BuildExecutionResult, observedAt: Long): Long? =
    observedAt.takeIf { result.succeeded }

internal fun missionCompletionVerified(state: MissionState): Boolean =
    state.phase == MissionPhase.DONE && !state.running && state.verificationCoverage().missing.isEmpty()

@Composable
internal fun VerifiedOperationBadge(label:String) {
    Row(Modifier.testTag("verified-operation-badge"),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Icon(Icons.Filled.CheckCircle,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
        Text(label,style=MaterialTheme.typography.labelMedium)
    }
}
