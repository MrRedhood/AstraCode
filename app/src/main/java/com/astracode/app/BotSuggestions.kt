package com.astracode.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

internal enum class BotSuggestion(val label: String, val reason: String) {
    ReviewFailedAction("Review tool activity","The latest recorded tool action failed."),
    DraftFileReview("Draft file review","A source file is open. This only fills the chat draft."),
    OpenProjectTasks("Open project tasks","Continue planned work in this workspace."),
}

internal fun suggestAstraBotAction(
    busy: Boolean, lastToolFailed: Boolean, fileOpen: Boolean, draftEmpty: Boolean, inProject: Boolean,
): BotSuggestion? = when {
    busy -> null
    lastToolFailed -> BotSuggestion.ReviewFailedAction
    fileOpen && draftEmpty -> BotSuggestion.DraftFileReview
    inProject -> BotSuggestion.OpenProjectTasks
    else -> null
}

@Composable
internal fun BotSuggestionPanel(suggestion: BotSuggestion?, open: (BotSuggestion) -> Unit) {
    if (suggestion == null) return
    Text("Suggested next", style = MaterialTheme.typography.labelMedium)
    Note(suggestion.reason)
    TextButton(onClick = { open(suggestion) }, modifier = Modifier.testTag("astrabot-suggested-action")) {
        Text(suggestion.label)
    }
}
