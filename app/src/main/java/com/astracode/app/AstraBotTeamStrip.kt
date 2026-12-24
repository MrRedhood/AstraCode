package com.astracode.app

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun AstraBotTeamStrip(agents: List<ComparisonAgentProgress>, color: Color, accessory: RobotAccessory) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)
        .testTag("astrabot-team-strip"),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AstraBot(Expression.Team,Modifier.size(36.dp),announce = false,accentColor = color,accessory = accessory)
        agents.forEach { agent ->
            Surface(shape = MaterialTheme.shapes.small,color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.widthIn(min = 85.dp,max = 132.dp).padding(horizontal = 7.dp,vertical = 4.dp)) {
                    Text(agent.role,style = MaterialTheme.typography.labelMedium,maxLines = 1,overflow = TextOverflow.Ellipsis)
                    if (ValueAnimator.areAnimatorsEnabled()&&LocalAstraMotionAllowed.current) AnimatedContent(agent.stage,label = "Agent handoff") {
                        Text(it.label,style = MaterialTheme.typography.labelSmall)
                    } else Text(agent.stage.label,style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
