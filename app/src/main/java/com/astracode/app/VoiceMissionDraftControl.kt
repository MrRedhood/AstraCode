package com.astracode.app

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

internal fun voiceMissionDraft(transcript: String): String? {
    val draft = transcript.filterNot { it.isISOControl() && it !in "\n\t" }.trim()
    return draft.takeIf { it.isNotBlank() && it.length <= 3500 && cleaned(it) == it }
}

@Composable
internal fun VoiceMissionDraftControl(enabled: Boolean, hasDraft: Boolean, prepare: (String) -> Unit) {
    var review by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    val result = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reply ->
        if (reply.resultCode == Activity.RESULT_OK) {
            val text = reply.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
            if (text.isNotBlank()) {
                review = text.take(3500)
                if (text.length > 3500) message = "The transcript was shortened to 3,500 characters."
            } else message = "No speech was transcribed."
        }
    }
    TextButton(enabled = enabled,onClick = {
        message = ""
        runCatching {
            result.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1)
                .putExtra(RecognizerIntent.EXTRA_PROMPT,"Describe your application"))
        }.onFailure { message = "No Android speech recognizer is available." }
    },modifier = Modifier.testTag("dictate-mission-goal")) { Text("Dictate mission goal") }
    Note("Uses your Android speech recognizer, which may need a network. Review the transcript before using it.")
    if (message.isNotBlank()) Note(message)
    val draft = review
    if (draft != null) AlertDialog(onDismissRequest = { review = null },title = { Text("Review spoken mission goal") },text = {
        Column {
            Note("This fills a draft. No message is sent and the mission does not start here.")
            if (message.isNotBlank()) Note(message)
            OutlinedTextField(draft,{ review = it.take(3500) },modifier = Modifier.fillMaxWidth().testTag("spoken-mission-transcript"),
                label = { Text("Transcript") },maxLines = 6)
            if (draft.isNotBlank() && voiceMissionDraft(draft) == null) Note("Remove sensitive values before using this transcript.")
        }
    },confirmButton = {
        val usable = voiceMissionDraft(draft)
        TextButton(onClick = { if (usable != null) { prepare(usable); review = null } },enabled = enabled && usable != null,
            modifier = Modifier.testTag("apply-spoken-mission-goal")) {
            Text(if (hasDraft) "Replace mission draft" else "Use as mission draft")
        }
    },dismissButton = { TextButton(onClick = { review = null }) { Text("Cancel") } })
}

